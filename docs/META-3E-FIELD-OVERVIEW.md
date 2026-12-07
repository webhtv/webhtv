# META-3E-FIELD-OVERVIEW — Android PC-style field source overview

## Goal and approved scope
Show every metadata field in one scrollable overview with direct source checkboxes, within-field priority order, touch drag on Mobile, D-pad up/down on TV, and applicable priority/aggregate mode controls. Preserve saved field rules, global source flags and resource bindings; correct the IMDb/source row mapping crash. User selected the full PC-style overview via metadata_config_scope on 2026-12-05. No new metadata retrieval/merge semantics.

- Lane: standard; branch dev2; base 838692199ecfe2b2764af176fcc7c1389bf03ad5. Initial dirty paths: none.
- Start/estimate: 20:41 CST; UI/test ~10m, build/device ~6m, closure ~2m; target 20:59 CST.
- Closed write scope: main/java/com/fongmi/android/tv/ui/dialog/MetadataFieldRulesDialog.java; main/res/layout/{dialog_metadata_field_rules,adapter_metadata_field_source,item_metadata_field_section}.xml; main/res/{values,values-zh-rCN}/metadata_fields.xml; test/java/com/fongmi/android/tv/metadata/{MetadataFieldRulesUiTest,MetadataFieldRulesTest}.java; this document (paths beneath app/src except docs). Optional new layout files only if needed.
- Only device 192.168.50.3:5557; install-r, no data clearing or persistent match changes; reversible field edits must be restored exactly. No PC writes, dependency changes, commits by child, or backend/API changes.

## Decision and best-practice basis
Established standard: PC /home/maple/.dsh/worktrees/webhtv-pc-d700b86c/dev3 at cc682e11907ffb5ed799be7cee1912348d4906c7, apps/desktop-flutter/lib/ui/meta_sources_page.dart:95-163: per-field mode + checked enabled sources in ordered list, unchecked disabled below, drag constrained to field. Access 2026-12-05, grade A (source). Existing Android MetadataFieldRules.java:15-45,97-115 defines 13 fields, 5 origins, field support, modes and normalization; MetadataPreferences.java:33-39 persists existing v1 JSON and policy revision (A, current base). Existing PlayerButtonConfigDialog.java:88-128 supplies AndroidX ItemTouchHelper Mobile-only drag precedent (A).

Primary platform docs read 2026-12-05:
- https://developer.android.com/reference/androidx/recyclerview/widget/ItemTouchHelper.Callback — getMovementFlags restricts directions, onMove mutates adapter order and calls notifyItemMoved, canDropOver restricts targets. Grade A official docs via cloud Markdown extraction; no snippet-only basis.
- https://developer.android.com/training/tv/get-started/controllers — all functionality operable with up/down/left/right/select/back; pointer actions must match D-pad operations. Grade A official docs via cloud Markdown extraction.
- Local UI truth: existing Material3 outlined controls, shape_shell_proxy_dialog, LightDialog, bounded window and fixed footer; no new design system.
Other evidence classes (upstream candidate commits/issues/reverts, unrelated mature projects, papers/benchmarks) are inapplicable: no dependency/upstream integration, algorithm/performance claim or binary change; exact PC feature and existing AndroidX/local precedent settle interaction.

Alternatives: unchanged UI fails approved visible controls and currently crashes; verbatim PC touch-only drag fails TV accessibility; narrow adaptation uses existing rule schema and per-field supported sources, checkboxes, Mobile drag and TV-accessible move actions. Chosen narrow adaptation; preserve field capabilities rather than introduce aggregate for scalar fields. Default/all-off semantics remain unchanged; global-off/unconfigured labels remain truthful. No extra requests, dependency cost or ABI ownership change.

## Frozen seams and task book
Hybrid topology: Lead freezes existing APIs and owns documentation/state/acceptance; UI child owns complete visual implementation + UI source/layout regression tests. MetadataFieldRules and MetadataPreferences production code remain read-only. Rule.withRule normalization and supports/supportsAggregate are the source of truth; origin identity, never array ordinal, keys controls.

1. [x] Requirements approved; existing contract frozen; pre-state crash captured. Lead run1.
2. [x] UI implementation and focused regressions. Child field-overview-ui run1/3; frozen at21:00:28 CST.
3. [x] Lead final review,31 Mobile tests, both ARM64 builds and5557 acceptance. Lead run1; independent reviewer field-overview-check run1/1 found no known defect.
4. [ ] Record evidence and task_guard finish atomic commit/tag; no push. Lead run1.

## Acceptance
- All 13 field sections visible/reachable in one overview; no field selector or per-source action subdialog. Direct checked/unchecked source controls; only supported origins (IMDb ratings only, Site scalar fields, photos TMDB/Douban, comments Douban).
- Enabled sources sorted; unchecked sources shown below; toggling affects only current field; enable appends; complete disable allowed; global flags/bindings untouched.
- Mobile drag only within one field and between enabled rows; up/down controls allow TV-only operation, boundaries no-op/disabled and focus remains on moved origin; no cross-field drop.
- Applicable fields retain PRIORITY/AGGREGATE controls and unsupported fields cannot select aggregation. Changes save immediately with existing v1 JSON and survive reopen; reset-all only on deliberate reset.
- Controls readable, minimum touch targets, visible D-pad focus, fixed reachable footer, bounded small-window layout. No intrusive focus stealing on touch, no rebuild-induced scroll jump while reordering.
- Focused behavior/source/XML tests plus original rule/preferences/resolution tests; ARM64 Mobile/Leanback builds. UI screenshots at same viewport/theme with Before/After; original field window crashes so After-only note is required, not a fabricated Before.

## Evidence and risks
- Before: ~/.cache/webhtv-inline-device/field-overview/before-settings.png and before.xml. Clicking field entry reproduces FATAL EXCEPTION at MetadataFieldRulesDialog.show:54, ArrayIndexOutOfBoundsException length=4/index=4; pre-window screenshot cannot exist. before-field.png is crash aftermath, not baseline valid UI.
- Known defect routed: origin enum has IMDB and SOURCE but fixed array has four controls; UI rewrite must use origin identity and remove ordinal indexing.
- Native-view test found an inherited repeated-layout loop: configureWindow unconditionally clearFlags/setSoftInputMode from global-layout callbacks. Child captured child-native-stack.log (configureWindow:367 / performTraversals), stopped the hung run, and made attribute writes conditional in the same scoped dialog. Lead reviewed the minimal idempotency diff; actual-window test and5557 opening now pass.
- Rollback: recovery/META-3E-MATCH-RANK/20261205202426-838692199ecf; no migration needed.

## Final acceptance — 2026-12-05

- Child Leanback ARM64 regression:15/15, zero failure/error/skip (UI10 + rules5); red14/6 expected failures preceded implementation. Actual Robolectric window covers13 sections, supported origins, custom-rule preservation, IMDb toggle/move/focus, mode/reset/Close, isolated preferences and footer bounds at360x640,640x320,900x420,640x200. Logs: child-red.log, child-native-fixed.log.
- Lead independent verification: both Leanback and Mobile ARM64 debug assemblies plus Mobile field-UI/rules/preferences suites: BUILD SUCCESSFUL in3m8s,20/20. Initial resolution/merge test patterns matched no suite; corrected exact-name run of MetadataFieldResolutionTest6 and TmdbSourceMergerTest5: BUILD SUCCESSFUL in1m2s,11/11. Total31 Mobile tests; no failures/errors/skips. Logs: lead-build.log, lead-resolution.log. git diff --check passed.
- Lead reviewed all changed production/resource/test files; independent read-only reviewer checked origin identities, supported-only controls, per-field persistence, enabled/same-field drag, stable IDs, focus links, lifecycle and idempotent sizing. No additional known defect found. Backend APIs, schema, source/global switches and merge production code unchanged.
- Installed only Leanback ARM64 debug5.6.0/560 on192.168.50.3:5557 via install-r. No uninstall/data clear, playback, match or season changes. Settings activity is non-exported; used native UI navigation.
- Device1920x1080, unchanged theme/wallpaper: editor opens; D-pad ring visible; TITLE/TMDB down action persists DOUBAN,TMDB,BANGUMI,SOURCE and keeps focus on TMDB arrow. Disabling it places unchecked TMDB below enabled origins and survives reopen. Rating PRIORITY/AGGREGATE saves; IMDb reachable; D-pad reaches final PEOPLE section and fixed footer; Reset and remote Close operate.
- Visual gate: prior editor crashes before rendering, so no reliable Before dialog exists. Use before-crash.log with After captures after-overview.png, after-focus.png, after-unchecked.png, after-imdb.png and after-bottom.png. before-settings.png/after-settings.png retain settings context; before-field.png is crash aftermath, not a fabricated baseline.
- Preservation: restored all13 rules to original defaults. After force-stop, removed only the test-created detail_metadata_fields_v1 XML entry, originally absent; every other preference byte preserved. All10 original metadata/TMDB/season-related keys match pre-action snapshot exactly; SHA256 e40ee14de7cc3e7eebad78ad7a7693f05aa34387ffc81274a7607f8393f785dd. Restarted app on Home. See after-preservation-evidence.json. No raw preferences committed.
- Verification boundary: Mobile build/UI tests and enabled-only, field-local drag wiring accepted; no physical-phone touch-drag result claimed. No other device used.
- Routed risks: IMDb/source ordinal crash eliminated and device verified; inherited layout loop fixed and native-view/device verified; initial unmatched regression patterns corrected and11 regressions passed. No unhandled known defect remains. Device harness RATINGS typo and immediate asynchronous-preference read were resolved using actual RATING key and settled UI/persisted state, without production changes.
- Timing:20:59 target moved to21:09 for native-window regression; device navigation/preservation and correcting unmatched test filters extended closure. No scope expansion or optional cleanup. Full local evidence: /home/maple/.cache/webhtv-inline-device/field-overview/.

## Recovery anchor
Objective/scope/approval above; guard META-3E-FIELD-OVERVIEW active on base838692199ecfe2b2764af176fcc7c1389bf03ad5; no protected dirty files. Seven implementation/test/layout/resource paths and this document are verified, child frozen. Lead acceptance passed:31 Mobile tests,15 child Leanback tests, dual ARM64 builds, final diff review and5557 visual/input/persistence checks; original device storage restored. Rollback is prior recovery tag above. No unresolved blocker; physical-phone drag is an explicitly unclaimed validation boundary. Next action: task_guard finish atomic commit plus unique annotated recovery tag, without push.
