const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_yafatou_123";
const BOB_UID = "bob_yafatou_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("fav_1")
      .set({
        userId: ALICE_UID,
        title: "Hack",
        content: "No",
        space: "CHAT",
        createdAt: new Date(Date.now() - 1000),
      })
  );
});

test("Owner can create and partially update UserProfile; cross-user and ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Fatou",
      email: "fatou@example.com",
      language: "fr",
      schoolLevel: "UNIVERSITE",
      themeMode: "OBSIDIAN_NEON",
      webSearchDefault: true,
      autoReadAloud: false,
      reasoningMode: "BALANCED",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      schoolLevel: "LYCEE",
      autoReadAloud: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt mutation rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Ghost field rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Cross-user PII read/write rejected
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Owner can manage conversations, messages, favorites, and search_history; invalid payloads fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Empty list query works without undefined property error
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );

  // Create conversation (no @DocumentId id key)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set({
        userId: ALICE_UID,
        title: "Cours de Kotlin",
        space: "CODE",
        lastPreview: "Comment utiliser Flow ?",
        webSearchEnabled: false,
        messageCount: 1,
        createdAt: now,
        updatedAt: now,
      })
  );

  // Reject extra id field
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_bad")
      .set({
        id: "conv_bad",
        userId: ALICE_UID,
        title: "Bad",
        space: "CODE",
        lastPreview: "x",
        webSearchEnabled: false,
        messageCount: 1,
        createdAt: now,
        updatedAt: now,
      })
  );

  // Create message with optional fields omitted
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .collection("messages")
      .doc("msg_1")
      .set({
        userId: ALICE_UID,
        role: "user",
        content: "Explique StateFlow en Kotlin.",
        space: "CODE",
        webGrounded: false,
        createdAt: now,
      })
  );

  // Create favorite
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("fav_1")
      .set({
        userId: ALICE_UID,
        title: "StateFlow",
        content: "StateFlow est un flux chaud observable...",
        space: "CODE",
        tags: ["kotlin", "android"],
        createdAt: now,
      })
  );

  // Create search history
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("search_history")
      .doc("search_1")
      .set({
        userId: ALICE_UID,
        query: "Firebase AI Logic Android 2026",
        summary: "Firebase AI Logic permet d'appeler Gemini...",
        space: "WEB",
        createdAt: now,
      })
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("search_history")
      .doc("search_future")
      .set({
        userId: ALICE_UID,
        query: "Future",
        summary: "x",
        space: "WEB",
        createdAt: new Date(Date.now() + 120000),
      })
  );

  // Cross-user access rejected
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("fav_1")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .get()
  );
});

test("Clients cannot forge subscription or payment transactions; owner can read own verified records", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Seed server-verified records using rules disabled
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subscription")
      .doc("current")
      .set({
        userId: ALICE_UID,
        planId: "monthly",
        status: "ACTIVE",
        provider: "WAVE",
        expiresAt: new Date(Date.now() + 30 * 24 * 60 * 60 * 1000),
        updatedAt: new Date(),
      });
    await adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payment_transactions")
      .doc("yf_tx_1")
      .set({
        txId: "yf_tx_1",
        userId: ALICE_UID,
        planId: "monthly",
        provider: "WAVE",
        amountXof: 2500,
        currency: "XOF",
        durationDays: 30,
        status: "SUCCEEDED",
        createdAt: new Date(),
        updatedAt: new Date(),
      });
    await adminDb.collection("server_payment_index").doc("yf_tx_1").set({
      userId: ALICE_UID,
      provider: "WAVE",
    });
  });

  // Owner CAN read their own verified subscription & transaction
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").get()
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("payment_transactions").doc("yf_tx_1").get()
  );

  // Owner CANNOT create, update, or delete subscription or payment transactions
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").set({
      userId: ALICE_UID,
      planId: "yearly",
      status: "ACTIVE",
      expiresAt: new Date(Date.now() + 365 * 24 * 60 * 60 * 1000),
      updatedAt: new Date(),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").update({
      planId: "yearly",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").delete()
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("payment_transactions").doc("yf_fake").set({
      txId: "yf_fake",
      status: "SUCCEEDED",
    })
  );

  // Cross-user and unauthenticated users cannot read or write
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("payment_transactions").doc("yf_tx_1").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("subscription").doc("current").get()
  );

  // Internal webhook index is completely blocked for everyone
  await assertFails(aliceDb.collection("server_payment_index").doc("yf_tx_1").get());
  await assertFails(bobDb.collection("server_payment_index").doc("yf_tx_1").set({ userId: BOB_UID }));
});
