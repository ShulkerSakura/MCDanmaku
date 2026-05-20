# Debug Session: username-resolution-mask

Status: [OPEN]

## Symptom

Logged-in username resolution only replaces the first one or two masked names. Later danmaku messages still show masked usernames like `云***`, `流***`.

## Hypotheses

1. Later `DANMU_MSG.info[2][0]` values are `0` or missing, so HTTP username lookup cannot be performed.
2. `BiliUserNameResolver` is not called for later messages due to callback/threading behavior.
3. HTTP username lookup succeeds in Python but fails in Java for later UIDs due to rate limiting or cookie/header differences.
4. HTTP username lookup succeeds but chat display uses fallback name because asynchronous completion order or exception fallback hides the resolved value.
5. Java parser extracts the wrong UID field for some Bilibili `DANMU_MSG` variants.

## Evidence Plan

- Add temporary diagnostic logs around parsed UID/raw username and resolver result.
- Reproduce with active danmaku.
- Use logs to determine whether the UID is valid, resolver is called, and HTTP lookup succeeds.
