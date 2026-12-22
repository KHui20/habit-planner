# T-020 — Test report (round 1)

Verdict: PASS · Gate: green · Criteria passed: 5/5

Branch `t-019-recover-source`. One product finding (F-1, a spec/code disagreement carried over from 0.1.0) needs
Kyle's ruling. It does not fail a T-020 criterion.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Suites re-created: HLC/merge properties, DB soak of at least 5,000 scenarios, planning engine, stats, UI for Script A / Part B | `TesterHlcMergePropertyTest` (13), `TesterDbConvergenceSoakTest` (2; 5,200 scenarios), `TesterRecurrenceOracleTest` (4), `TesterCascadeOracleTest` (5), `TesterPlacementUndoCopyTest` (17), `TesterLogicalDayTest` (5), `TesterStatsTest` (10), `TesterRulesTest` (10), `TesterScriptAUiTest` (9), `TesterScriptBUiTest` (12, 1 ignored) | pass | Device-only steps are listed below |
| Every behaviour rule has a named test | Traceability table below | pass | The two D25 "v0.2 change" items are not built yet |
| Three D17 tests and one D18 test, `@Ignore("Deferred to T-012 (D17/D18)")` | `TesterDeferredSyncTest`: `r31_cascadeDeleteAndDescendantCountFollowTheDisplayedTree`, `r32_aTimerStoppedByARemoteTombstoneFromAFastClockEndsNoLaterThanNow`, `r32_aTombstoneReleasedFromQuarantineNeverEndsATimerInTheFuture`, `d18_aSubtaskCreatedWhileItsParentIsDeletedElsewhereSurvivesAsATopLevelTask` | pass | All four fail today when un-ignored |
| Golden v2 database and a reusable test | `TesterGoldenDatabaseTest` (4), `commonTest/resources/golden/{v1,v2}/planner.db`, `golden/README.md` | pass | v1 added too, so migrate and backup run now |
| Gate green | `bash scripts/gate.sh` | pass | About 2 to 3 min. Shared tests rerun from scratch 3 of 3 green; UI tests 5 of 5 green |

Test counts: desktop 328 (5 ignored, 0 failed), Android host 152 (0 failed).

## Traceability (`docs/spec/behaviour-rules.md`)

Short names: Behaviour = `TesterBehaviourTest`, Rules = `TesterRulesTest`, UiA / UiB = `TesterScriptAUiTest` /
`TesterScriptBUiTest`, Place = `TesterPlacementUndoCopyTest`, Stats = `TesterStatsTest`, Day = `TesterLogicalDayTest`,
Casc = `TesterCascadeOracleTest`, Rec = `TesterRecurrenceOracleTest`, Merge = `TesterHlcMergePropertyTest`,
Soak = `TesterDbConvergenceSoakTest`, Golden = `TesterGoldenDatabaseTest`.

### 1. Days and time
| Rule | Test |
|---|---|
| `LogicalDay` is the only "today"; day start governs Today, Missed, streaks, stats, timer attribution | Rules.`s1_theDayStartGovernsMissedStreaksStatsAndWhereTimeIsCounted`; Day.`everyInstantBelongsToExactlyTheDayWhoseRangeContainsIt`; UiB.`b9_dayStartAtTwoKeepsOneInTheMorningOnYesterday` |
| Day start in a DST gap shifts by the gap (PD-12) | Day.`springForwardGapShiftsTheDayStartByTheGapInEveryZone`, `fallBackDayIs25HoursAndBothRepeatedHoursBelongToIt` |
| Weeks run Monday to Sunday | Behaviour.`s1_weeksRunMondayToSunday`; Place.`copyWeekKeepsEveryWeekdayAcrossTheYearEndAndSkipsEmptyDays`; Rec.`aTimesPerWeekHabitCountsItsWeekFromMondayAndIsNeverShownAsMissed`; UiA.`a22_a23_statsTodayCardStreakAndCalendar` |
| Time-zone override is a synced setting | Rules.`s1_theTimeZoneOverrideIsASyncedSetting`; Day.`todayFollowsTheSyncedZoneOverrideAndIgnoresAnUnknownOne` |

### 2. Items, occurrences and status
| Rule | Test |
|---|---|
| TASK and HABIT; projects; subtasks at any depth | Rules.`s7_theMasterListHoldsUnscheduledTasksSortedByPriorityThenDueDate` |
| Occurrence id `itemId:date`; a habit once per day, across devices | Behaviour.`s2_occurrenceIdIsItemColonDateAndAHabitAppearsOncePerDay`; Soak.`theSameHabitDayWrittenOnTwoDevicesIsOneRowAfterSync` |
| Status values; a tick writes status and `completed_at` as one action | Place.`aTickWritesStatusAndCompletedAtInOneTransaction`; UiA.`a2_a4_to_a8_firstLaunchAddingAndTicking` |
| Unfinished tasks stay as Missed with "Move to today"; no roll-over | UiA.`a28_yesterdaysUntickedTaskIsMissedNextMorningAndMovesToToday` |
| Missed lists stored open tasks only | Stats.`todayListsMissedTasksOnlyNeverRecurringMisses` |
| Subtasks ticked by hand; parent never auto-completes; k/n; counted only via the parent | Stats.`parentShowsKOfNAndNeverCompletesItself`, `todayIsNeverJudgedAsMissedSkippedAndMovedAreNotJudgedAndSubItemsAreLeftOut`; UiA.`a10_subtasksShowOneOfTwoAndNeverTickTheParent` |
| Daily, Weekdays, EveryNDays, TimesPerWeek | Rec.`everyRuleMatchesTheReferenceOnEveryDay`; UiA.`a2_a4_to_a8_firstLaunchAddingAndTicking` (A6) |
| Future occurrences generated on demand; stored only when recorded | Rules.`s2_futureOccurrencesAreGeneratedOnDemandAndStoredOnlyWhenSomethingIsRecorded` |
| Deleting a task deletes its subtasks, confirmed with the count | UiB.`section2_deletingATaskAsksWithTheSubtaskCountAndRemovesThemAll`; Behaviour.`deletingAParentDeletesItsSubtasksAndStopsTheirTimer` |
| v0.2 change D25: "Show deleted", restore for 30 days | Not built; no test |

### 3. Timers and time log
| Rule | Test |
|---|---|
| One timer at a time | UiA.`a11_to_a15_timersPauseResumeSurviveAKillAndManualLogging`; Place.`randomPlanningKeepsMovedLinesFrozenOneTimerAtMostAndNoOverlaps` |
| Pause stops; resume starts a new entry | UiA.`a11_to_a15_...` (A13) |
| A running timer survives close and reopen | UiA.`a11_to_a15_...` (A14, A27) |
| Moving a line stops its timer at that instant, in one transaction | Behaviour.`s3_movingALineWithARunningTimerStopsItAtTheMoveInstant`; Place.`aMoveWithARunningTimerAndPushedLinesIsOneTransaction`; UiB.`section3_aRunningTimerStopsWhenTheLineMovesFromTheScreen` |
| Delete stops the timer at the delete instant, also by sync | Behaviour.`deletingAParentDeletesItsSubtasksAndStopsTheirTimer`, `known_R32_remoteTombstoneStopsTheTimerAtTheTombstoneClockEvenIfThatIsInTheFuture`; Soak.`replicasConvergeAndMatchTheModelOverMoreThanFiveThousandSeededScenarios` |
| Manual log 1 to 1440, 0 refused with the message; reaching the target highlights and does not tick | UiA.`a11_to_a15_...` (A15); UiB.`section3_reachingTheTargetHighlightsTheBadgeAndDoesNotTick` |
| Minutes attributed per PD-4 (the occurrence's date), summed, never stored | Stats.`minutesFollowTheOccurrenceDayNotTheClockOfTheEntry`; Behaviour.`s3_timerRunningAcrossMidnightIsAttributedToTheOccurrenceDay_PD4`; `TesterSchemaMigrationTest.generatedDatabaseEqualsReferenceBuiltFromTheSpecFile` (no total column) |

### 4. Time frames, placement and cascade
| Rule | Test |
|---|---|
| Any item can have start and duration; no duration counts as 1 minute | Behaviour.`s4_timedLineWithNoDurationCountsAsOneMinuteAndNeverOverlaps`; UiB.`b1_to_b4_timeBlocksResizeReorderAndCascadeOff` |
| One placement function for add, copy, snooze, move to date, add to day | Casc.`placingSeveralCopiesNeverOverlapsAndSkipsMovedAwayItems`; Place.`aPlusOneDayLineLandingOnAnOccupiedSlotIsPushedFurtherNotWrappedToTheMorning`, `aCopyIntoAnOccupiedSlotIsPlacedByTheCascadeAndSkipsItemsMovedAwayThere` |
| Cascade on by default; per-day toggle; default from settings | Rules.`s4_newDaysFollowTheCascadeDefaultAndEachDayCanOverrideIt` |
| Gaps travel; resize repacks (B2); reorder keeps the first start (B3); add and snooze never overlap | Casc.`cascadeOnMatchesTheOracleForRandomDays`, `theOracleItselfFollowsTheWorkedExamples`; UiB.`b1_to_b4_...` |
| Cascade off changes only the edited item (B4) | Casc.`cascadeOffChangesOnlyTheEditedLine`; UiB.`b1_to_b4_...` |
| Past the day end keeps order, shows "+1 day", never wraps, also on copy | Casc.`aLineThatWouldWrapPastTheDayEndKeepsItsOrderAndShowsPlusOneDay`; Place.`plusOneDayLinesKeepTheFlagOnSnoozeMoveCopyDayCopyWeekCopyItemAndUndo` |

### 5. Moves, snooze and Undo
| Rule | Test |
|---|---|
| One-tap tomorrow and "Move to date"; original shows "Moved to" with only "Undo move" (A21, B8) | UiA.`a20_a21_a27_skipMoveToTomorrowAndForceStop`; UiB.`b8_moveToDateShowsMovedToAndUndoPutsLunchBack` |
| A MOVED line refuses every write except Undo, in the service layer | Place.`aMovedLineRefusesEveryWritePathAndOnlyUndoMoveReopensIt` |
| The move stores the pushed lines (`occurrence.pushed`) | Golden.`everyGoldenDatabaseReadsBackThroughTheApp` |
| Undo restores exactly unless ticked on the new day | Place.`withNoEditsAfterTheMoveUndoRestoresBothDaysExactly`, `undoIsRefusedOnceTheMovedLineWasTickedOrSkippedAndSoIsMovingItBack` |
| Pushed lines settle; added lines never move; edited lines stay; no overlaps | Rules.`s5_aPushedLineSettlesAtTheEarliestFreeTimeAtOrAfterItsOldOne`; Place.`undoAfterLaterEditsNeverOverlapsNeverMovesLaterAdditionsAndLeavesEditedLines`, `aPushedLineWhoseLengthOrStartWasEditedStaysWhereTheUserPutIt` |
| Moving back is an Undo while untouched, else refused | Behaviour.`s5_undoMoveIsRefusedOnceTheMovedLineWasTickedAndMovingBackIsUndoWhileUntouched`; Place.`undoIsRefusedOnceTheMovedLineWasTickedOrSkippedAndSoIsMovingItBack` |
| v0.2 change D25: "Moved to" rows hidden, "Show moved" | Not built; no test |

### 6. Copy
| Rule | Test |
|---|---|
| Item, day and week copies are unticked with no time; D34 keeps start, length, day offset | Place.`d34_copiesKeepStartLengthAndDayOffsetAndDropStatusCompletionAndLoggedTime`; UiA.`a16_to_a19_copyItemEditTheCopyCopyDayAndCopyWeek` |
| A habit lands once per day | Place.`aDailyHabitLandsOnlyOnceOnADayItIsAlreadyScheduledFor` |
| Copy week keeps weekdays | Place.`copyWeekKeepsEveryWeekdayAcrossTheYearEndAndSkipsEmptyDays` |
| Copies skip items MOVED away; placement uses cascade | Place.`aCopyIntoAnOccupiedSlotIsPlacedByTheCascadeAndSkipsItemsMovedAwayThere` |
| Editing a copy never changes the original | Place.`editingACopyNeverChangesTheOriginalAndCopyingTwiceAddsNothing`; UiA.`a16_to_a19_...` (A17) |

### 7. Plan list, projects and detail
| Rule | Test |
|---|---|
| Unscheduled tasks by priority; "Today" and "Add to date" for any task or subtask (B5 to B7) | Rules.`s7_theMasterListHolds...`; UiB.`b5_to_b7_planProjectSubtaskBreadcrumbAndAddToDate` |
| Breadcrumb project > parent > item; each part opens its page | UiB.`b5_to_b7_...` (item parts); UiB.`section7_theProjectPartOfTheBreadcrumbOpensItsPage` (**ignored, finding F-1**) |
| Back returns to the originating day | UiB.`section7_backFromAnItemReturnsToTheDayItWasOpenedFrom` |

### 8. Stats
| Rule | Test |
|---|---|
| Streaks per habit; a skipped day does not count against you | Stats.`dailyStreaksMatchTheReferenceForRandomHistories`, `daysOffAWeekdayRuleDoNotBreakTheStreak`, `aQuotaStreakCountsWholeWeeksAndTheRunningWeekCannotBreakIt`, `streaksAreOnlyOfferedForLiveHabits` |
| Today card "k of n done"; week % ignores today | Stats.`percentIsDoneOverDoneAndMissedRoundedHalfUp`, `todayIsNeverJudgedAs...`, `anEmptyDayAndAnEmptyWeekHaveNoPercentageAndNoMinutes`; UiA.`a22_a23_...` |
| PD-1 to PD-16 | Only the reconstructable ones are tested by name (see OPEN QUESTIONS) |

### 9. Change log and merge
| Rule | Test |
|---|---|
| One change row per field with HLC; LWW; tombstones | Rules.`s9_everyWriteAppendsOneChangeRowPerChangedFieldWithARisingClockAndDeletesAreTombstones`; Merge.`mergeIsCommutative`, `mergeIsAssociative`, `mergeIsIdempotent`, `replicasConvergeForAnyOrderWithDuplicatesAndRelays`, `aTombstoneHidesTheEntityExactlyWhenItIsTheWinningDeletedValue` |
| Meta row at init; HLC never backwards; clock warning | Rules.`s9_theMetaRowExistsFromTheStartWithTheDeviceId`; Merge.`hlcNeverMovesBackwardsWhateverThePhysicalClockDoes`, `hlcRestoredFromTheStoredValueContinuesAboveIt`; UiB.`section9_aClockFarAheadShowsTheWarningInSettings` |
| More than 24 h ahead quarantined and re-checked; outcome per change | Behaviour.`s9_remoteChangesMoreThan24hAheadAreQuarantinedAndAcceptedOnceTheClockCatchesUp`; Merge.`hlcReceiveIsAboveBothClocksAndRefusesMoreThan24HoursAhead`; Soak (quarantined and released counts) |
| Same validators local and remote; reads normalise; parent cycle broken | Rules.`s9_localAndRemoteWritesUseTheSameValidators`; Behaviour.`known_remoteEntityRulesAreNotValidatedPriorityTimeZoneAndParentCycle_readNormalises`; Soak (17 broken cycles) |
| Deferred D17 / D18 | `TesterDeferredSyncTest` (4 ignored) |

### 10. Platform
| Rule | Test |
|---|---|
| minSdk 26, targetSdk 36, compileSdk 37, id, label | Rules.`s10_androidBuildKeepsItsSdkLevelsIdAndLabel`; also checked on the built release APK with `aapt2 dump badging` |
| `Planner(...)` built off the main thread | UiB.`section10_theDatabaseIsOpenedOffTheUiThread` (the shared `App` path; an open failure: `section10_aDatabaseThatCannotBeOpenedShowsAMessageInsteadOfCrashing`) |
| Schema v2 has the 11 tables; v1 to v2 adds `occurrence.pushed` | `TesterSchemaMigrationTest.specHasElevenTablesAndEightIndexes`, `v1DatabaseMigratesToV2KeepsEveryRowAndIsBackedUp`; Golden.`everyGoldenDatabaseOpensThroughTheRealFactoryWithEveryOldRowUnchangedAndABackupWhenMigrated` |

## Script A / Part B coverage
Automated on the real screens (headless window, real database file): A2, A4 to A23 (A14 and A27 as a restart over the
same file), A26 (approximated at font scale 2.0), A27, A28, B1 to B9.

Still needs the phone:
- A1 install (the release APK's certificate SHA-256 does match README).
- A3 cold start under 1.5 s.
- A24 airplane mode (the built APK requests no network permission).
- A25 dark mode and rotation.
- A26 with Android's real largest font.
- A9 and B3 drag feel.
- A14 and A27 as a real process kill on Android.

## Golden database
- Regenerate as described in `shared/src/commonTest/resources/golden/README.md` (env `PLANNER_REGENERATE_GOLDEN`).
- The checked-in file is never opened; the test copies it to a temp folder and opens it through the real JVM driver
  factory and `MigrationGuard`. The Android factory is not run against the fixture.
- Two regenerations gave identical bytes. The check against the checked-in file compares rows, not bytes, because
  SQLite stamps its version in the file header.

## Release APK (D35)
`releaseRuntimeClasspath` is identical before and after adding the UI-test library. The APK is 1,812,096 bytes both
times with 86 entries each; only `META-INF/version-control-info.textproto` (the git revision) differs.
`classes.dex` is identical. `release-mappings/` is unchanged.

## Edge cases run
- [x] Midnight and DST boundary (Day; Behaviour s1 tests; `aTwoOclockDayStartKeepsTheSmallHoursOnYesterdayAcrossTheYearEnd`)
- [x] Week start Monday (there is no week-start setting; D5 fixes Monday)
- [x] Empty day / empty week (Stats.`anEmptyDayAndAnEmptyWeek...`; copy week with empty days; UI empty states)
- [x] Duplicate then edit original (Place.`editingACopy...`)
- [x] Timer running across midnight (Behaviour.`s3_timerRunningAcrossMidnight...`)
- [x] Tombstoned item does not reappear (Merge.`aLaterEditDoesNotResurrectADeletedEntityButALaterUndeleteDoes`; Soak)
- [x] "+1 day" lines and MOVED lines (section 4 and 5 rows above)
- [x] Sync properties: commutative, associative, idempotent, convergent (property seed 20261222, 500 iterations; soak
  seed 20261222, 5,200 scenarios, 239,879 local writes, 4,972,464 duplicate deliveries, 9,313 quarantined, 8,946
  restarts)

## Findings
1. **F-1 (spec vs code): the project part of the breadcrumb does nothing.** Rule: §7 / B6, "each part opens its page".
   Steps: add a task to a project, schedule it, open it from Today, tap the project name. Expected: a project page (or
   the project in Plan). Actual: plain text with no click action. The 0.1.0 APK did the same, and the app has no
   project page, so this is not a recovery error. Repro: `section7_theProjectPartOfTheBreadcrumbOpensItsPage`
   (`@Ignore`d).

No data-loss, sync or planning defect was found.

## For the Developer
- **F-14 (from T-028, `tools/` is outside the Tester's write area):** `tools/check_release_dex.py` line 73 matches a
  manifest component only when `android:name` is its first attribute, so others are skipped without a message.
- **For T-012:** `TesterBehaviourTest.known_R31_...` and `known_R32_...` assert today's behaviour. Update them when the
  four ignored D17/D18 tests are switched on.

## Failures
None.

## OPEN QUESTIONS (spec ambiguity)
- F-1: should tapping the project name in the path open something (for example Plan at that project), or is it right
  as plain text, with §7 / B6 reworded?
- The PD-1 to PD-16 text is lost. PD-2, PD-3, PD-8 (streaks, percentage, quota), PD-4, PD-6, PD-12 and PD-14 can be
  traced in the history reports; PD-1, PD-5, PD-7, PD-9 to PD-11, PD-13, PD-15 and PD-16 cannot. Accept the current
  stats behaviour, as pinned by `TesterStatsTest`, as the rule?
