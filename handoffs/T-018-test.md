# T-018 — Test report (round 1)

**Current verdict: PASS (round 2, at the end). The sections below up to "Round 2" are the round 1 record.**

Verdict: FAIL · Gate: flaky (= red) · Criteria passed: 7/8

Branch `t-018-project-list`, production code at `c196ffc`. One defect (D-1): an item page can close itself right after
it opens or is returned to. Everything else passed. No production file was changed in the repo.
Not run on a phone or emulator (none here).

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Drag projects to reorder; order persists; synced change on `project.sort_key` | Data: `TesterProjectListTest.thousandsOfRandomMoves…` (1,500 moves), `…EmptyEqualOrForeignSortKeys…`. UI: `theInboxAndHabitsCannotBeDisplaced…`, `moveUpAndMoveDown…`, `draggingToTheTopEdgeScrollsUp…`; dev's `ProjectListUiTest` (persist after restart) | pass | Only `sortKey` changes are written, also when keys run out of room |
| Arrow hides/shows tasks (down = shown, left = hidden); per device, not in the change log | dev's `theArrowHidesAndShows…`; `aMissingCorruptOrUnwritablePreferenceFile…` (2,000 ids, bad UTF-8, folder in place of file); screenshot check of both arrows | pass | Android `SharedDevicePrefs` has no unit test (no Robolectric); read only |
| Edit project: rename, change colour | `blankNamesAreRefusedAndLongUnicodeAndEmojiNames…` (20,000 chars, emoji, RTL, replay); UI `aSixtyCharacterEmojiName…DoubleFontSize…`, `aThreeHundredCharacterName…` | pass | Blank (incl. NBSP, ideographic space) refused and writes nothing |
| Delete: confirmation shows the number of tasks | `cancellingTheDeleteWritesNothing…` ("2 tasks and 1 habit"), deep-tree test (8 tasks, 1 habit) | pass | Cancel writes nothing, the timer keeps running |
| Project and all tasks/subtasks go to the trash together (D29) | `aDeepTreeWithHabitsMovedPushedAndRunningLines…`, `aDeleteThatFailsPartWay…`, `deletingAProjectInThe011Database…` | pass | One transaction: a failure before any of the 5 writes leaves every table as it was. No row removed. Outside lines keep their times. Second delete writes nothing |
| Logged time stays in stats | deep-tree test, 0.1.1-database test, replica property test, UI Stats check | pass | Minutes by day and by item identical over 61 days; running timer stopped at the delete |
| No schema change; golden-db test green | `TesterGoldenDatabaseTest` in the gate; `aPopulated011DatabaseIsOpenedAndReadWithoutASingleByteChanging` | pass | Golden fixtures unchanged. Opening and reading writes nothing, makes no backup. `TimeEntry.sq` gains one SELECT only |
| (D43) Project name in the path opens Plan at that project, unfolds it; **Back returns** | `openingAnItemPageManyTimesNeverClosesItByItself` (new, fails), `theSubtaskPath…`, `aHabitsPath…`, restore test (fail intermittently); the other D43 tests | **FAIL** | D-1. Opening Plan and unfolding work; returning to the item does not reliably. `section7_theProjectPart…` re-enabled and passing (closes T-020 F-1) |

## Attacks on shared and changed code
| Area | How | Result |
|---|---|---|
| Today drag (shared `Reorderable`) | Real long-press drags over rows of unequal height, four in a row (short over tall, tall to the end and back), checklist, a tiny drag, a scrolled day with a running timer | Order, cascade times and "nothing written for a tiny drag" as expected |
| Plan no longer lazy | Scroll place and unfolded subtasks over an item page, a tab switch, the project view, and save/restore of the saveable state | Kept |
| Replicas | kotest-property, seed 20261223, 250 iterations: A deletes projects, both edit apart, shuffled, duplicated, chunked delivery | Tables, field clocks, stats and Plan tree converge; redelivery changes nothing; more than 100 deletes had logged minutes |
| Release mapping | Shipped `release-mappings/0.1.1-mapping.txt` = `main`'s (same blob, SHA-256 `bd0d9c65…`), untouched by `assembleRelease --rerun-tasks`; with `-PsaveReleaseMapping` it refuses. In a scratch clone the flag writes a missing file and accepts an identical one | pass |
| Release APK | `assembleRelease` (R8, 1,828,480 bytes), `check_release_dex.py` 0 missing; signer SHA-256 `2029dbde…` = shipped 0.1.1; `versionName` 0.1.1, `versionCode` 2, no new permission | pass |

## Edge cases run
- [x] Midnight and DST boundary: not touched by this change; existing suites green
- [x] Week-start setting: not touched; existing suites green
- [x] Empty day / empty week (everything deleted shows the first-run Today; empty project)
- [ ] Duplicate then edit original: not touched by this change
- [x] Timer running at a project delete (also on a replica)
- [x] Tombstoned item reappears? (no: days, Missed, Plan, streaks)
- [x] Sync properties: idempotent, convergent (seed 20261223); commutative/associative in `TesterHlcMergePropertyTest`

## Gate and flakiness
| Run | Result |
|---|---|
| `bash scripts/gate.sh`, twice | green (the second on `3251565`) |
| `./gradlew check --rerun-tasks` 1 to 3 (before a container restart) | green: 373 desktop tests, 4 skipped (`TesterDeferredSyncTest`, T-012), 152 Android host |
| `./gradlew check --rerun-tasks` 4 | **red**: 2 of 373 failed, both D-1 |
| Screen tests looped with 4 busy CPU processes, shipped code | 5 of 12 runs red |
| `TesterProjectListUiTest` on the unchanged code, after adding the repro | 3 of 3 runs red |
| Same loop, 49 screen tests, with the trial fix below (scratch clone only) | 6 of 6 green |

One other red in the loop was a mistake in my checklist drag test (it measured rows before they had moved); fixed.

## Failures
1. **D-1 — D43 "Back returns to the item": the item page closes itself.**
   - Steps: open an item from Today (or return to it from the Plan view opened through its path). Repeat a few times.
   - Expected: the page stays. Actual: now and then it leaves at once, as if the item had been deleted (seen for a task,
     a subtask and a habit, none deleted). Nothing is written or lost.
   - Repro: `./gradlew :shared:desktopTest --tests '*openingAnItemPageManyTimes*' --rerun` (a race: with the test alone,
     2 of 4 runs failed, at rounds 4 and 15; with the whole class, 3 of 3).
   - Cause: `ItemDetailScreen.kt:75-76`, added in `c196ffc`:
     `LaunchedEffect(loaded) { if (loaded?.first == ref && detail == null) onBack() }`.
     `loaded` is read when the effect runs, `detail` was captured when the screen was composed. A first load that
     arrives in between gives "loaded for this page" and "no item" at once. A trace showed no missing-item result from
     the loader for any live item.
   - Trial fix (not applied): read both from one value, `loaded?.first == ref && loaded?.second == null`. With it the
     repro passed 4 of 4 (1,200 opens) and the loaded loop 6 of 6; the deleted-item tests still passed.
   - Regression: `main` only leaves after it has seen the item (`seen` flag), so it does not have this.
   - On a phone: observed only in the desktop test runtime. Whether Android's dispatch order allows it could not be
     checked here; nothing in the code rules it out.

## Observations (not failures)
1. A task added with the "New task" button (or the Inbox "+ Task") into a project whose list is hidden is saved
   but not visible until the arrow is tapped; only the project's own "+ Task" unfolds it (`PlanScreen.kt`,
   `PlanAction.NewTask`). Found by reading the code.
2. After a project delete, "Minutes by item" shows one "Deleted item" row per deleted item that had time.
3. `versionCode` is still 2, the same as the installed 0.1.1. The build handed to Kyle must raise it (T-026).

## Device-only checks (for Kyle's next build)
Long-press drag of a project, also to the screen edge; Today's drag; hide a list, kill the app, reopen; project
name in an item's path followed by the phone's Back gesture; open the same item many times in a row.

## Settled since the developer handoff
- D44: habits are trashed with their project (as built; counted in the confirmation).
- D45: single deletes should also keep logged time. That is T-022, not a T-018 failure.

## OPEN QUESTIONS (spec ambiguity)
None.

---

# Round 2

Verdict: PASS · Gate: green · Criteria passed: 8/8

Product code at `c7a4135` (handoff `22e560d`), tests at `f70aa91`. Changes since round 1: `ItemDetailScreen.kt` (D-1)
and `PlanScreen.kt` (unfold the project picked for a new task). No schema, data-layer or build change.
Not run on a phone or emulator.

## D-1, item page closes itself: fixed
The effect now keys on one captured value and judges that same value, so a newly arrived load can no longer be paired
with an older "no item". (D43) "Back returns to the item": **pass**.

| Run on the fixed code | Result |
|---|---|
| `openingAnItemPageManyTimes…` alone, `--rerun`, 16 times (4,800 opens) | 16 of 16 green |
| All screen suites (55 tests) with 4 busy CPU processes on 4 cores, 6 times | 6 of 6 green |
| `bash scripts/gate.sh` | green |
| `./gradlew check --rerun-tasks`, 4 times | 4 of 4 green: 380 desktop tests, 4 skipped (T-012), 152 Android host |

The repro still detects the defect: with the two screen files put back to `a84d1cb` (scratch clone) it failed in 1 of 3
runs (round 1: 3 of 3, and 2 of 4 alone). It is a race, so the repeat count matters more than any single run.

## Leave-when-deleted still works
| Case | Test | Result |
|---|---|---|
| Item deleted elsewhere while its page is open, 40 pages, half deleted before the page had loaded | `aPageWhoseItemIsDeletedElsewhereAlwaysLeaves…` (new) | pass |
| Deleted subtask page leaves once; its parent page stays | `aDeletedSubtaskPageLeavesAndItsParentPageStays` (new) | pass |
| Project deleted under a whole stack; delete from the item's own menu | round 1 tests, developer's D43 test | pass |

## Adding into a hidden project
| Case | Test | Result |
|---|---|---|
| Inbox "+ Task", hidden project picked: only that one unfolds, on Add and not on picking | `theInboxAddButtonUnfoldsOnlyTheProjectPicked…` (new) | pass |
| Cancel after picking; or picking then going back to "None": nothing unfolds | `aCancelledNewTaskDialogOrAChoiceTakenBack…` (new) | pass |
| "New task" button, other hidden projects untouched | developer's `aTaskAddedFromNewTaskUnfolds…` | pass |
| Subtask added from an item page into a hidden project: it shows on that page; folds unchanged | `aSubtaskAddedFromTheItemPage…` (new) | pass |

The two unfold tests fail 3 of 3 runs on the old `PlanScreen.kt`. A subtask cannot be added from the Plan list into a
hidden project, because its parent row is hidden too.

## Release check
`assembleRelease` 1,828,480 bytes, `check_release_dex.py` 0 missing, signer `2029dbde…`, 0.1.1 (2) unchanged, shipped
mapping file untouched (`bd0d9c65…`).

## Observations (not failures)
- A project header's own "+ Task" unfolds as soon as the dialog opens, so cancelling leaves it unfolded (as before).
- Choosing "Habit" in "New task" with a hidden project also unfolds it, although the habit is listed under Habits.
- Observations 2 and 3 of round 1 stand ("Deleted item" rows; `versionCode` must rise in T-026).

## Device-only checks
As in round 1.

## Failures
None.

## OPEN QUESTIONS (spec ambiguity)
None.
