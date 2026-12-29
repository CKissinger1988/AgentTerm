# Voice coding input

ClydeVibe's terminal toolbar includes a microphone action and the `Ctrl+Shift+V` shortcut. It launches Android's configured speech-recognition service using free-form dictation, so Google Speech Services can be used when selected as the device provider.

Recognized text is inserted into the active terminal at the cursor. It is **not executed automatically**: review the transcription and press Enter yourself. This keeps spoken prompts safe when the active tab is a shell or coding-agent CLI.

Speech recognition is delegated to Android; ClydeVibe does not record or upload audio itself. Availability, offline recognition, language support, and provider choice depend on the device's installed speech service and Android settings.

If no recognizer is installed or enabled, ClydeVibe displays a clear message instead of failing silently.
