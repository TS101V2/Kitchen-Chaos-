const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_1";
const BOB_UID = "bob_uid_2";
const CHARLIE_UID = "charlie_uid_3";
const ROOM_CODE = "CHEF42";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function nowPast() {
  return new Date(Date.now() - 2000);
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("rooms").where("publicRoom", "==", true).where("status", "==", "waiting").get());
  await assertFails(unauthDb.collection("rooms").doc(ROOM_CODE).get());
});

test("User profile with economy wallet, cosmetics, and level progress enforces strict ownership", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t = nowPast();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Chef Alice",
      chefSkinId: "classic_toque",
      equippedOutfitId: "classic_apron",
      equippedTrailId: "trail_flour",
      unlockedCosmetics: ["classic_toque", "onion_cap", "classic_apron", "trail_flour"],
      coins: 150,
      gems: 10,
      totalScore: 0,
      totalStars: 0,
      ordersServed: 0,
      gamesPlayed: 0,
      dailyOrdersProgress: 0,
      dailyShiftsProgress: 0,
      dailyClaimedIds: [],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Economy update succeeds for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      coins: 50,
      gems: 15,
      chefSkinId: "cat_ears",
      unlockedCosmetics: ["classic_toque", "onion_cap", "cat_ears", "classic_apron", "trail_flour"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Negative coins rejected & ghost field rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      coins: -10,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user access rejected
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ totalScore: 9999, updatedAt: new Date(Date.now() - 1000) }));

  // Level progress create & update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("progress").doc("w5_l1").set({
      userId: ALICE_UID,
      levelId: "w5_l1",
      stars: 3,
      highScore: 640,
      ordersCompleted: 8,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("progress").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("progress").get());
});

test("Multiplayer room host (sequential room then batch player+gameState), join, chat, voice, and 6-world support", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const t = nowPast();

  // Step 1: Host creates room doc first (mirrors KitchenRepository.hostRoom)
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).set({
      roomCode: ROOM_CODE,
      hostId: ALICE_UID,
      hostName: "Alice",
      roomName: "Glacier Kitchen",
      worldIndex: 5,
      levelIndex: 3,
      status: "waiting",
      publicRoom: true,
      maxPlayers: 4,
      memberUids: [ALICE_UID],
      playerCount: 1,
      createdAt: t,
      updatedAt: t,
    })
  );

  // Step 2: Host creates host player & initial gameState/current in a batch
  const hostBatch = aliceDb.batch();
  hostBatch.set(aliceDb.collection("rooms").doc(ROOM_CODE).collection("players").doc(ALICE_UID), {
    userId: ALICE_UID,
    displayName: "Alice",
    chefSkinId: "classic_toque",
    equippedOutfitId: "classic_apron",
    colorIndex: 0,
    ready: true,
    posX: 4.5,
    posZ: 3.0,
    facingYaw: 0.0,
    holdingItem: "",
    dashing: false,
    chopping: false,
    actionSeq: 0,
    actionType: "",
    memberUids: [ALICE_UID],
    createdAt: t,
    updatedAt: t,
  });
  hostBatch.set(aliceDb.collection("rooms").doc(ROOM_CODE).collection("gameState").doc("current"), {
    hostId: ALICE_UID,
    matchPhase: "lobby",
    worldIndex: 5,
    levelIndex: 3,
    tick: 0,
    remainingSec: 180,
    score: 0,
    combo: 0,
    ordersServed: 0,
    ordersFailed: 0,
    orders: [],
    stations: [],
    processedSeqs: {},
    chefItems: {},
    memberUids: [ALICE_UID],
    updatedAt: t,
  });
  await assertSucceeds(hostBatch.commit());

  // Public room query succeeds; unfiltered query fails
  await assertSucceeds(
    bobDb.collection("rooms").where("publicRoom", "==", true).where("status", "==", "waiting").get()
  );
  await assertFails(bobDb.collection("rooms").get());

  // Bob joins waiting room
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [ALICE_UID, BOB_UID],
      playerCount: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob can immediately read gameState/current even before host syncs gameState.memberUids
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("gameState").doc("current").get()
  );

  // Bob cannot hijack host settings
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      status: "playing",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("players").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      chefSkinId: "cat_ears",
      equippedOutfitId: "ocean_sous",
      colorIndex: 1,
      ready: true,
      posX: 3.5,
      posZ: 4.0,
      facingYaw: 0.0,
      holdingItem: "",
      dashing: false,
      chopping: false,
      actionSeq: 0,
      actionType: "",
      memberUids: [ALICE_UID, BOB_UID],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Bob sends chat message and voice packet
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("messages").doc("msg_1").set({
      senderId: BOB_UID,
      senderName: "Bob",
      text: "Chopping tomatoes!",
      callout: false,
      memberUids: [ALICE_UID, BOB_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      speaking: true,
      audioLevel: 0.72,
      seq: 1,
      audioData: "AQIDBA==",
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: t,
    })
  );

  // Scoped member queries succeed; non-member Charlie is blocked
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).collection("players").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).collection("messages").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).collection("voice").where("memberUids", "array-contains", ALICE_UID).get()
  );

  await assertFails(charlieDb.collection("rooms").doc(ROOM_CODE).collection("gameState").doc("current").get());
  await assertFails(charlieDb.collection("rooms").doc(ROOM_CODE).collection("messages").doc("msg_1").get());
  await assertFails(charlieDb.collection("rooms").doc(ROOM_CODE).collection("messages").get());
  await assertFails(
    charlieDb.collection("rooms").doc(ROOM_CODE).collection("messages").where("memberUids", "array-contains", ALICE_UID).get()
  );

  // Terminal state locking
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).update({
      status: "finished",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc(ROOM_CODE).update({
      status: "waiting",
      updatedAt: new Date(Date.now() - 200),
    })
  );
});
