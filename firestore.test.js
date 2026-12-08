const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_teacher_123";
const BOB_UID = "bob_teacher_456";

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

test("Unauthenticated user cannot read, write, or delete any user data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection(`users/${ALICE_UID}/students`).limit(1).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/subjects`).limit(1).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/marks`).limit(1).get());

  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/students`).doc("2026_1").set({
      rollNumber: 1,
      name: "Rahim",
      year: 2026,
    })
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: 25,
      written: 60,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );
});

test("Cross-user isolation: Bob cannot read, write, or delete Alice's records", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/students`).doc("2026_1").set({
      rollNumber: 1,
      name: "Rahim",
      year: 2026,
    });
    await db.collection(`users/${ALICE_UID}/subjects`).doc("101").set({
      id: "101",
      title: "Bangla 1st Paper",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: true,
      maxMcq: 30,
      hasWritten: true,
      maxWritten: 70,
      hasPractical: false,
      maxPractical: 0,
    });
    await db.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: 25,
      written: 60,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection(`users/${ALICE_UID}/students`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/subjects`).doc("101").get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").get());
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/students`).doc("2026_1").set({
      rollNumber: 1,
      name: "Hijacked",
      year: 2026,
    })
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").delete()
  );
});

test("Authenticated owner: valid Kotlin SyncManager payloads, queries, updates, and deletes succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Create student, subject, and mark (including null practical)
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_1").set({
      rollNumber: 1,
      name: "Karim",
      year: 2026,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("101").set({
      id: "101",
      title: "Bangla 1st Paper",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: true,
      maxMcq: 30,
      hasWritten: true,
      maxWritten: 70,
      hasPractical: false,
      maxPractical: 0,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: 24,
      written: 55,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );

  // Overwrite via .set() (triggers update rule)
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: 26,
      written: 58,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );

  // SyncManager queries: hasCloudData, pullAllFromCloud, deleteStudentAndMarks, syncSubjectDeletionOrTransfer
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/students`).limit(1).get());
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/marks`)
      .where("year", "==", 2026)
      .where("rollNumber", "==", 1)
      .get()
  );
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/marks`)
      .where("subjectId", "==", "101")
      .get()
  );

  // Delete operations
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").delete()
  );
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_1").delete());
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("101").delete());
});

test("Schema validation rejects ghost fields, negative marks, invalid terms, and mismatched IDs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Ghost field on student
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_2").set({
      rollNumber: 2,
      name: "Student Two",
      year: 2026,
      isAdmin: true,
    })
  );

  // Mismatched subject.id
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("101").set({
      id: "999",
      title: "Bangla 1st Paper",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: true,
      maxMcq: 30,
      hasWritten: true,
      maxWritten: 70,
      hasPractical: false,
      maxPractical: 0,
    })
  );

  // Negative mark
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: -5,
      written: 50,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );

  // Invalid term
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_INVALID_1_101").set({
      rollNumber: 1,
      subjectId: "101",
      mcq: 20,
      written: 50,
      practical: null,
      year: 2026,
      term: "INVALID_TERM",
    })
  );

  // Top-level unknown collection blocked by catch-all
  await assertFails(
    aliceDb.collection("students").doc("2026_1").set({
      rollNumber: 1,
      name: "Leak",
      year: 2026,
    })
  );
});

test("Updating legacy cloud documents with extra fields succeeds when replaced with clean valid schema documents", async () => {
  // Pre-populate legacy document with an old extra field bypassing rules
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/students`).doc("2026_99").set({
      rollNumber: 99,
      name: "Legacy Student",
      year: 2026,
      oldExtraField: "legacy_value",
      deprecatedFlag: true,
    });
    await db.collection(`users/${ALICE_UID}/subjects`).doc("199").set({
      id: "199",
      title: "Legacy Subject",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: false,
      maxMcq: 0,
      hasWritten: true,
      maxWritten: 100,
      hasPractical: false,
      maxPractical: 0,
      legacySubjectCode: "SUBJ_199",
    });
    await db.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_99_199").set({
      rollNumber: 99,
      subjectId: "199",
      mcq: 0,
      written: 80,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
      legacyTeacherNotes: "migrated",
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Replacing legacy documents with clean, valid schema documents must succeed!
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_99").set({
      rollNumber: 99,
      name: "Updated Student",
      year: 2026,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("199").set({
      id: "199",
      title: "Updated Clean Subject",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: false,
      maxMcq: 0,
      hasWritten: true,
      maxWritten: 100,
      hasPractical: false,
      maxPractical: 0,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_99_199").set({
      rollNumber: 99,
      subjectId: "199",
      mcq: null,
      written: 85,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );

  // But updates attempting to alter immutable keys must still fail
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_99").set({
      rollNumber: 100, // changed rollNumber
      name: "Altered Roll",
      year: 2026,
    })
  );

  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("199").set({
      id: "999", // changed id
      title: "Altered ID",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: false,
      maxMcq: 0,
      hasWritten: true,
      maxWritten: 100,
      hasPractical: false,
      maxPractical: 0,
    })
  );

  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_99_199").set({
      rollNumber: 99,
      subjectId: "199",
      mcq: null,
      written: 85,
      practical: null,
      year: 2026,
      term: "BARSHIK", // changed term
    })
  );
});

test("Overwriting legacy documents missing immutable properties or deleting old cloud records succeeds", async () => {
  // Documents without rollNumber/year or subject id or mark term
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection(`users/${ALICE_UID}/students`).doc("2026_88").set({
      name: "Old Student No Year Or Roll",
    });
    await db.collection(`users/${ALICE_UID}/subjects`).doc("188").set({
      title: "Old Subject No ID",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: false,
      maxMcq: 0,
      hasWritten: true,
      maxWritten: 100,
      hasPractical: false,
      maxPractical: 0,
    });
    await db.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_88_188").set({
      written: 65,
    });
    await db.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_88_OLD").set({
      written: 40,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Overwriting with valid documents
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/students`).doc("2026_88").set({
      rollNumber: 88,
      name: "Updated Student 88",
      year: 2026,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/subjects`).doc("188").set({
      id: "188",
      title: "Updated Subject 188",
      maxMarks: 100,
      passMarks: 33,
      hasMcq: false,
      maxMcq: 0,
      hasWritten: true,
      maxWritten: 100,
      hasPractical: false,
      maxPractical: 0,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_88_188").set({
      rollNumber: 88,
      subjectId: "188",
      mcq: null,
      written: 65,
      practical: null,
      year: 2026,
      term: "ARDHOBARSHIK",
    })
  );

  // Deleting missing cloud document during deleteMissingFromCloud
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/marks`).doc("2026_ARDHOBARSHIK_88_OLD").delete()
  );
});


