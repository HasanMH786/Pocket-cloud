const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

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

test("Unauthenticated users cannot read or write any PocketCloud collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("nodes").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(unauthDb.collection("node_directory").doc("PC-8421").get());
  await assertFails(unauthDb.collection("hub_posts").where("memberUids", "array-contains", ALICE_UID).get());
});

test("Owner can create and partially update UserProfile, WatchProgress, and LinkedNode", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      defaultServerCode: "PC-8421",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Node",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable userId / createdAt tampering
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("watch_progress").doc("movie_1").set({
      mediaKey: "movie_1",
      title: "Inception",
      positionMs: 120000,
      durationMs: 8880000,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("linked_nodes").doc("peer_bob").set({
      ownerUid: ALICE_UID,
      serverCode: "PC-9901",
      displayName: "Bob Phone",
      host: "192.168.1.44",
      port: 8421,
      relayUrl: "wss://relay.pocketcloud.local/ws",
      transport: "LAN",
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's private data", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      defaultServerCode: "PC-8421",
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("users").doc(ALICE_UID).collection("linked_nodes").doc("peer_1").set({
      ownerUid: ALICE_UID,
      serverCode: "PC-1111",
      displayName: "Studio NAS",
      host: "192.168.1.50",
      port: 8421,
      relayUrl: "",
      transport: "LAN",
      createdAt: past,
      updatedAt: past,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("linked_nodes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ displayName: "Hacked" }));
});

test("NetworkNode, NodeDirectoryEntry, and HubPost enforce membership and unfiltered query rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("nodes").doc(ALICE_UID).set({
      ownerUid: ALICE_UID,
      ownerName: "Alice",
      deviceName: "Pixel 9",
      serverCode: "PC-8421",
      localIp: "192.168.1.15",
      port: 8421,
      relayUrl: "wss://relay.pocketcloud.local/ws",
      online: true,
      batteryPct: 92,
      thermalStatus: "Nominal",
      sharedCount: 14,
      memberUids: [ALICE_UID],
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("node_directory").doc("PC-8421").set({
      ownerUid: ALICE_UID,
      ownerName: "Alice",
      deviceName: "Pixel 9",
      serverCode: "PC-8421",
      localIp: "192.168.1.15",
      port: 8421,
      relayUrl: "wss://relay.pocketcloud.local/ws",
      online: true,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Filtered query matching Kotlin repository succeeds for Alice
  await assertSucceeds(
    aliceDb.collection("nodes").where("memberUids", "array-contains", ALICE_UID).get()
  );

  // Unfiltered list query on nodes fails
  await assertFails(aliceDb.collection("nodes").get());

  // Bob can resolve exact Server Code doc via get, but cannot list directory or read Alice's non-member node
  await assertSucceeds(bobDb.collection("node_directory").doc("PC-8421").get());
  await assertFails(bobDb.collection("node_directory").get());
  await assertFails(bobDb.collection("nodes").doc(ALICE_UID).get());

  // HubPost creation & filtered query
  await assertSucceeds(
    aliceDb.collection("hub_posts").doc("post_1").set({
      authorUid: ALICE_UID,
      authorName: "Alice",
      message: "Added 4K Movies folder",
      attachedServerCode: "PC-8421",
      memberUids: [ALICE_UID],
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.collection("hub_posts").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertFails(bobDb.collection("hub_posts").doc("post_1").get());
});
