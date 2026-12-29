# C-UPDATE-ROOM-20261229 — Room update compatibility

## Recovery anchor

- Request: fix common in-app update admission upstream first. Base `7a82719ad5ed59211c31b99f94249954ecd576d5`, branch `Silent1566` (Room 38). No schema or playback change in this repository.
- Evidence (2026-12-29): `app/src/main/java/com/fongmi/android/tv/bean/Update.java#hasUpdate` compared package names/codes, not database versions. This checkout’s `v5.6.0-202609241253` exports 37; `v5.6.0-beta-202612221051` exports 38. The downstream 51→50 failure is a separate instance, not a reason to change these numbers.
- Leaving the comparison unchanged permits regressions. Package ordering alone does not detect a later build using an older schema. Publish `databaseVersion` from the checked-in schema; reject release candidates below either channel or with conflicting identities at equal version. Verify Room did not rewrite the schema in CI. Older clients ignore the extra JSON field; patched clients do not offer manifests with unknown or older database versions.
- Tests: `UpdateDatabaseTest` reproduced unsafe eligibility before the patch; 3 admission and 5 routing cases passed afterward. `scripts/tests/test_release_room_schema.py` covers four channel/identity cases. No live upload or installation performed.
- Next: port the checks to the publisher and restore its already-released schema. Rollback: revert this scoped commit only; keep incompatible APKs out of release channels.
