# Chronicle.Service.Scrobbler.Netflix

Sends Netflix movie playback (title, progress, completion) to
[Chronicle](https://github.com/thegoddamnbeckster/Chronicle), whichever
Netflix profile is watching.

**Status: feasibility testing. No application has been built yet.**

## Layout

| Folder | Contents |
|---|---|
| `windows-extension/` | Browser extension for Windows |
| `android/core/` | Code shared by the two Android apps |
| `android/tv/` | Android TV app |
| `android/phone/` | Android phone app |
| `docs/` | Design notes |
| `feasibility/harness/` | Throwaway test tools |
| `feasibility/results/` | Summarised test results |
| `feasibility/raw/` | Raw device captures, never committed |

The Android apps use no browser at any point.

## License

MIT
