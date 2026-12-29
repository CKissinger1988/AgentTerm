# Encrypted API environments

The API workbench supports named environment profiles independent of saved request collections.

- Enter one or more `KEY=value` variables in the session environment field and choose **Save env**.
- The complete environment text is encrypted with AES-GCM using a per-install Android Keystore key before it is written to app-private SharedPreferences.
- The encryption key is not stored with the ciphertext and is not exported to the project. The profile name is authenticated as AES-GCM additional data so ciphertext cannot be silently swapped between named environments.
- **Envs** loads a saved environment into the in-memory request editor; saved profiles can also be deleted.
- Request collections continue to store URL templates and non-sensitive request structure only. Environment values are not copied into request collection files.
- If Android invalidates or removes the Keystore key (for example after app-data removal), old environments cannot be decrypted. Delete and recreate those profiles.
- This is local at-rest encryption, not cloud synchronization or a guarantee of hardware-backed key storage on every Android device.
