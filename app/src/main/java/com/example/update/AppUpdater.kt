package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.example.data.isFirebaseConfigured
import com.example.model.AppReleaseConfig
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

enum class UpdateSource(val label: String) {
    FIREBASE_AND_GITHUB("Firebase + GitHub"),
    FIREBASE_ONLY("Firebase Release"),
    GITHUB_RELEASE("GitHub Release"),
    GITHUB_TAG("GitHub Repo")
}

data class GitHubReleaseMetadata(
    val tagName: String,
    val releaseName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String? = null,
    val apkAssetName: String? = null,
    val apkSizeBytes: Long = 0L,
    val versionCodeHint: Int = 0
)

data class AppUpdateInfo(
    val currentVersionCode: Int,
    val currentVersionName: String,
    val latestVersionCode: Int,
    val latestVersionName: String,
    val minSupportedVersionCode: Int,
    val releaseTag: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val releasePageUrl: String,
    val apkAssetName: String? = null,
    val apkSizeBytes: Long = 0L,
    val source: UpdateSource = UpdateSource.GITHUB_RELEASE,
    val isMandatory: Boolean = false,
    val isUpdateAvailable: Boolean = false
)

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class UpToDate(
        val checkedAtMs: Long,
        val latestVersionName: String,
        val sourceLabel: String
    ) : UpdateCheckState
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

object VersionComparator {
    private val versionCodeRegex = Regex("""(?:versionCode|build)\s*[:=#]\s*(\d+)""", RegexOption.IGNORE_CASE)

    fun normalizeVersionName(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        return trimmed.substringBefore("+").ifBlank { "1.0" }
    }

    fun parseNumericSegments(raw: String): List<Int> {
        val core = normalizeVersionName(raw).substringBefore("-")
        return core.split(".").mapNotNull { part ->
            part.trim().toIntOrNull()
        }.ifEmpty { listOf(0) }
    }

    fun compareVersions(a: String, b: String): Int {
        val segA = parseNumericSegments(a)
        val segB = parseNumericSegments(b)
        val maxLen = maxOf(segA.size, segB.size)
        for (i in 0 until maxLen) {
            val va = segA.getOrElse(i) { 0 }
            val vb = segB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun isNewerBuild(
        currentCode: Int,
        currentName: String,
        remoteCode: Int,
        remoteName: String
    ): Boolean {
        if (remoteCode > currentCode) return true
        if (remoteCode > 0 && remoteCode < currentCode) {
            return compareVersions(remoteName, currentName) > 0
        }
        return compareVersions(remoteName, currentName) > 0
    }

    fun extractVersionCodeHint(text: String): Int {
        val match = versionCodeRegex.find(text) ?: return 0
        return match.groupValues.getOrNull(1)?.toIntOrNull() ?: 0
    }
}

object GitHubReleaseClient {
    private const val CONNECT_TIMEOUT_MS = 7000
    private const val READ_TIMEOUT_MS = 8000

    var testJsonFetcher: ((String) -> String?)? = null

    suspend fun fetchLatest(owner: String, repo: String): GitHubReleaseMetadata? =
        withContext(Dispatchers.IO) {
            val safeOwner = owner.trim().ifBlank { BuildConfig.GITHUB_OWNER }
            val safeRepo = repo.trim().ifBlank { BuildConfig.GITHUB_REPO }

            val mockFetcher = testJsonFetcher
            if (mockFetcher != null) {
                val raw = mockFetcher("https://api.github.com/repos/$safeOwner/$safeRepo/releases/latest")
                if (raw != null) {
                    val obj = runCatching { JSONObject(raw) }.getOrNull()
                    if (obj != null) return@withContext parseReleaseJson(obj, safeOwner, safeRepo)
                }
            }

            // 1. Official /releases/latest endpoint
            val latestJson = requestJsonObject("https://api.github.com/repos/$safeOwner/$safeRepo/releases/latest")
            if (latestJson != null) {
                return@withContext parseReleaseJson(latestJson, safeOwner, safeRepo)
            }

            // 2. Fall back to newest release (including pre-release) via /releases?per_page=1
            val listArr = requestJsonArray("https://api.github.com/repos/$safeOwner/$safeRepo/releases?per_page=1")
            if (listArr != null && listArr.length() > 0) {
                val first = listArr.optJSONObject(0)
                if (first != null) {
                    return@withContext parseReleaseJson(first, safeOwner, safeRepo)
                }
            }

            // 3. Fall back to newest git tag on repo if no GitHub Release object exists yet
            val tagsArr = requestJsonArray("https://api.github.com/repos/$safeOwner/$safeRepo/tags?per_page=1")
            if (tagsArr != null && tagsArr.length() > 0) {
                val firstTag = tagsArr.optJSONObject(0)?.optString("name", "")?.trim().orEmpty()
                if (firstTag.isNotBlank()) {
                    val releaseUrl = "https://github.com/$safeOwner/$safeRepo/releases/tag/$firstTag"
                    return@withContext GitHubReleaseMetadata(
                        tagName = firstTag,
                        releaseName = "Release $firstTag",
                        releaseNotes = "Latest tagged build from $safeOwner/$safeRepo on GitHub.",
                        htmlUrl = releaseUrl
                    )
                }
            }

            null
        }

    internal fun parseReleaseJson(
        obj: JSONObject,
        owner: String,
        repo: String
    ): GitHubReleaseMetadata {
        val tagName = obj.optString("tag_name", "").ifBlank { "v${BuildConfig.VERSION_NAME}" }
        val name = obj.optString("name", "").ifBlank { "Kitchen Chaos $tagName" }
        val body = obj.optString("body", "").trim()
        val htmlUrl = obj.optString("html_url", "")
            .ifBlank { "https://github.com/$owner/$repo/releases/tag/$tagName" }

        var chosenApkUrl: String? = null
        var chosenApkName: String? = null
        var chosenApkSize = 0L

        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name", "")
                val download = asset.optString("browser_download_url", "")
                if (assetName.endsWith(".apk", ignoreCase = true) && download.startsWith("https://")) {
                    val isReleaseApk = assetName.contains("release", ignoreCase = true)
                    if (chosenApkUrl == null || isReleaseApk) {
                        chosenApkUrl = download
                        chosenApkName = assetName
                        chosenApkSize = asset.optLong("size", 0L)
                        if (isReleaseApk) break
                    }
                }
            }
        }

        return GitHubReleaseMetadata(
            tagName = tagName,
            releaseName = name,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkDownloadUrl = chosenApkUrl,
            apkAssetName = chosenApkName,
            apkSizeBytes = chosenApkSize,
            versionCodeHint = VersionComparator.extractVersionCodeHint(body)
        )
    }

    private fun requestJsonObject(urlString: String): JSONObject? {
        val raw = requestText(urlString) ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun requestJsonArray(urlString: String): JSONArray? {
        val raw = requestText(urlString) ?: return null
        return runCatching { JSONArray(raw) }.getOrNull()
    }

    private fun requestText(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "KitchenChaos-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else if (code == 404) {
                null
            } else {
                Log.w("AppUpdater", "GitHub API HTTP $code for $urlString")
                null
            }
        } catch (e: Exception) {
            Log.w("AppUpdater", "GitHub API request failed: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }
}

class AppUpdaterRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?,
    private val githubOwner: String = BuildConfig.GITHUB_OWNER,
    private val githubRepo: String = BuildConfig.GITHUB_REPO,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val githubFetcher: suspend (String, String) -> GitHubReleaseMetadata? = { owner, repo ->
        GitHubReleaseClient.fetchLatest(owner, repo)
    }
) {
    constructor(context: Context) : this(
        db = if (isFirebaseConfigured(context)) {
            FirebaseFirestore.getInstance(
                context.applicationContext.getString(R.string.firestore_database_id)
            )
        } else null,
        auth = if (isFirebaseConfigured(context)) Firebase.auth else null
    )

    fun isCurrentUserAdmin(): Boolean {
        val user = auth?.currentUser ?: return false
        return user.isEmailVerified && user.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)
    }

    fun observeFirebaseRelease(): Flow<AppReleaseConfig?> {
        val firestore = db ?: return flowOf(null)
        val uid = auth?.currentUser?.uid
        if (uid.isNullOrBlank()) return flowOf(null)

        val docRef = firestore.collection(COLLECTION_APP_CONFIG).document(DOC_RELEASE)
        return docRef.snapshots()
            .map { snap ->
                if (!snap.exists()) null
                else snap.toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(fsErr ?: error, OperationType.GET, docRef.path)
                emit(null)
            }
    }

    suspend fun fetchFirebaseReleaseOnce(): AppReleaseConfig? {
        val firestore = db ?: return null
        val uid = auth?.currentUser?.uid
        if (uid.isNullOrBlank()) return null

        val docRef = firestore.collection(COLLECTION_APP_CONFIG).document(DOC_RELEASE)
        return try {
            val snap = docRef.get().await()
            if (snap.exists()) {
                snap.toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path)
            null
        }
    }

    suspend fun checkForUpdates(cachedFirebaseConfig: AppReleaseConfig? = null): Result<AppUpdateInfo> {
        val fbConfig = cachedFirebaseConfig ?: fetchFirebaseReleaseOnce()
        val effectiveOwner = fbConfig?.githubOwner?.takeIf { it.isNotBlank() } ?: githubOwner
        val effectiveRepo = fbConfig?.githubRepo?.takeIf { it.isNotBlank() } ?: githubRepo

        val ghRelease = try {
            githubFetcher(effectiveOwner, effectiveRepo)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (fbConfig == null && ghRelease == null) {
            return Result.failure(
                IllegalStateException("Unable to reach GitHub ($effectiveOwner/$effectiveRepo) or Firebase release feed.")
            )
        }

        return Result.success(
            mergeReleaseMetadata(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                defaultOwner = effectiveOwner,
                defaultRepo = effectiveRepo,
                firebaseConfig = fbConfig,
                githubRelease = ghRelease
            )
        )
    }

    suspend fun publishGitHubReleaseToFirebase(): Result<AppReleaseConfig> {
        val firestore = db
            ?: return Result.failure(IllegalStateException("Firebase Firestore is not configured in this build."))
        val user = auth?.currentUser
            ?: return Result.failure(IllegalStateException("Sign in with Google before publishing release metadata."))

        val gh = githubFetcher(githubOwner, githubRepo)
        val releaseTag = (gh?.tagName?.takeIf { it.isNotBlank() } ?: "v$currentVersionName").take(40)
        val versionName = VersionComparator.normalizeVersionName(releaseTag).take(32)
        val versionCode = maxOf(
            gh?.versionCodeHint ?: 0,
            if (VersionComparator.compareVersions(versionName, currentVersionName) > 0) {
                currentVersionCode + 1
            } else {
                currentVersionCode
            }
        ).coerceIn(1, 1_000_000).toLong()

        val fallbackUrl = "https://github.com/$githubOwner/$githubRepo/releases"
        val rawDownloadUrl = gh?.apkDownloadUrl ?: gh?.htmlUrl ?: fallbackUrl
        val safeUrl = sanitizeUpdateUrl(rawDownloadUrl, githubOwner, githubRepo).take(400)
        val safeNotes = (gh?.releaseNotes?.ifBlank {
            "Synced from GitHub repository $githubOwner/$githubRepo ($releaseTag)."
        } ?: "Synced from GitHub repository $githubOwner/$githubRepo ($releaseTag).").take(1500)

        val payload = mapOf(
            "latestVersionCode" to versionCode,
            "latestVersionName" to versionName,
            "minSupportedVersionCode" to 1L,
            "releaseTag" to releaseTag,
            "githubOwner" to githubOwner.take(60),
            "githubRepo" to githubRepo.take(80),
            "downloadUrl" to safeUrl,
            "releaseNotes" to safeNotes,
            "forceUpdate" to false,
            "publishedByUid" to user.uid,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        val docRef = firestore.collection(COLLECTION_APP_CONFIG).document(DOC_RELEASE)
        return try {
            docRef.set(payload).await()
            Result.success(
                AppReleaseConfig(
                    id = DOC_RELEASE,
                    latestVersionCode = versionCode,
                    latestVersionName = versionName,
                    minSupportedVersionCode = 1L,
                    releaseTag = releaseTag,
                    githubOwner = githubOwner,
                    githubRepo = githubRepo,
                    downloadUrl = safeUrl,
                    releaseNotes = safeNotes,
                    forceUpdate = false,
                    publishedByUid = user.uid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun openUpdateUrl(context: Context, url: String): Boolean {
        val safeUrl = sanitizeUpdateUrl(url, githubOwner, githubRepo)
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w("AppUpdater", "Unable to open update URL $safeUrl: ${e.message}")
            false
        }
    }

    companion object {
        const val COLLECTION_APP_CONFIG = "appConfig"
        const val DOC_RELEASE = "release"
        const val OWNER_ADMIN_EMAIL = "aftsdv2@gmail.com"

        fun isTrustedUpdateUrl(url: String): Boolean {
            if (!url.startsWith("https://")) return false
            val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
            return host == "github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".githubusercontent.com") ||
                host.endsWith(".github.io") ||
                host.endsWith(".firebaseapp.com") ||
                host.endsWith(".web.app")
        }

        fun sanitizeUpdateUrl(url: String?, owner: String, repo: String): String {
            val fallback = "https://github.com/$owner/$repo/releases"
            val candidate = url?.trim().orEmpty()
            return if (isTrustedUpdateUrl(candidate)) candidate else fallback
        }

        fun mergeReleaseMetadata(
            currentVersionCode: Int,
            currentVersionName: String,
            defaultOwner: String,
            defaultRepo: String,
            firebaseConfig: AppReleaseConfig?,
            githubRelease: GitHubReleaseMetadata?
        ): AppUpdateInfo {
            val owner = firebaseConfig?.githubOwner?.takeIf { it.isNotBlank() } ?: defaultOwner
            val repo = firebaseConfig?.githubRepo?.takeIf { it.isNotBlank() } ?: defaultRepo
            val repoFallbackUrl = "https://github.com/$owner/$repo/releases"

            val fbVerName = firebaseConfig?.latestVersionName?.let(VersionComparator::normalizeVersionName)
            val fbVerCode = firebaseConfig?.latestVersionCode?.toInt() ?: 0
            val ghVerName = githubRelease?.tagName?.let(VersionComparator::normalizeVersionName)
            val ghVerCode = githubRelease?.versionCodeHint ?: 0

            val useGitHubAsPrimaryVersion = when {
                fbVerName == null -> true
                ghVerName == null -> false
                VersionComparator.compareVersions(ghVerName, fbVerName) > 0 -> true
                VersionComparator.compareVersions(ghVerName, fbVerName) == 0 && ghVerCode > fbVerCode -> true
                else -> false
            }

            val latestName = (if (useGitHubAsPrimaryVersion) ghVerName else fbVerName)
                ?: currentVersionName
            val latestCode = when {
                useGitHubAsPrimaryVersion -> maxOf(ghVerCode, currentVersionCode)
                else -> maxOf(fbVerCode, 1)
            }
            val effectiveCode = if (useGitHubAsPrimaryVersion && ghVerCode == 0) {
                if (VersionComparator.compareVersions(latestName, currentVersionName) > 0) {
                    currentVersionCode + 1
                } else {
                    currentVersionCode
                }
            } else {
                latestCode
            }

            val releaseTag = when {
                useGitHubAsPrimaryVersion && githubRelease != null -> githubRelease.tagName
                firebaseConfig != null && firebaseConfig.releaseTag.isNotBlank() -> firebaseConfig.releaseTag
                githubRelease != null -> githubRelease.tagName
                else -> "v$latestName"
            }

            val minSupported = (firebaseConfig?.minSupportedVersionCode?.toInt() ?: 1).coerceAtLeast(1)
            val mandatory = (firebaseConfig?.forceUpdate == true &&
                VersionComparator.isNewerBuild(currentVersionCode, currentVersionName, effectiveCode, latestName)) ||
                currentVersionCode < minSupported

            val rawDownloadUrl = githubRelease?.apkDownloadUrl
                ?: firebaseConfig?.downloadUrl?.takeIf { it.isNotBlank() }
                ?: githubRelease?.htmlUrl
                ?: repoFallbackUrl

            val safeDownloadUrl = sanitizeUpdateUrl(rawDownloadUrl, owner, repo)
            val safeReleasePageUrl = sanitizeUpdateUrl(
                githubRelease?.htmlUrl ?: firebaseConfig?.downloadUrl,
                owner,
                repo
            )

            val notes = listOfNotNull(
                firebaseConfig?.releaseNotes?.takeIf { it.isNotBlank() },
                githubRelease?.releaseNotes?.takeIf { it.isNotBlank() && it != firebaseConfig?.releaseNotes }
            ).firstOrNull() ?: "Latest release from $owner/$repo."

            val source = when {
                firebaseConfig != null && githubRelease != null -> UpdateSource.FIREBASE_AND_GITHUB
                firebaseConfig != null -> UpdateSource.FIREBASE_ONLY
                githubRelease?.apkDownloadUrl != null -> UpdateSource.GITHUB_RELEASE
                else -> UpdateSource.GITHUB_TAG
            }

            val updateAvailable = VersionComparator.isNewerBuild(
                currentCode = currentVersionCode,
                currentName = currentVersionName,
                remoteCode = effectiveCode,
                remoteName = latestName
            )

            return AppUpdateInfo(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                latestVersionCode = effectiveCode,
                latestVersionName = latestName,
                minSupportedVersionCode = minSupported,
                releaseTag = releaseTag,
                releaseNotes = notes,
                downloadUrl = safeDownloadUrl,
                releasePageUrl = safeReleasePageUrl,
                apkAssetName = githubRelease?.apkAssetName,
                apkSizeBytes = githubRelease?.apkSizeBytes ?: 0L,
                source = source,
                isMandatory = mandatory,
                isUpdateAvailable = updateAvailable
            )
        }
    }
}
