# Voice coding input

ClydeVibe's terminal toolbar includes a microphone action and the `Ctrl+Shift+V` shortcut. It launches Android's configured speech-recognition service using free-form dictation, so Google Speech Services can be used when selected as the device provider.

Recognized text is inserted at the cursor in the active terminal or source editor. In the terminal it is **not executed automatically**: review the transcription and press Enter yourself. In the editor it is inserted into the current file and remains unsaved until you save it.

Speech recognition is delegated to Android; ClydeVibe does not record or upload audio itself. Availability, offline recognition, language support, and provider choice depend on the device's installed speech service and Android settings.

If no recognizer is installed or enabled, ClydeVibe displays a clear message instead of failing silently.

### Live wake feedback

When the recognition provider emits partial results, the existing microphone notification shows a generic listening status or possible allow-listed action after “Hey Clyde.” Raw speech and filename/search arguments are not displayed or stored. Partial recognition never dispatches an action; only final recognition enters the existing command router.
