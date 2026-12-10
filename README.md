# FlipPulse AI v2.1.1 — Виправлення збірки GitHub Actions та папки ПК-розширення

- Версія додатка та ПК-модулів: **2.1.1** (`versionCode = 24`), постійний OTA-підпис `app/flippulse-ota.jks`, профіль `vysochak1-collab`.
- Виправлено помилку компіляції `Unresolved reference: withContext` / `Dispatchers` у `GitHubUpdater.kt`.
- Окремий архів для ПК `MEXC-PC-Desk-and-Autofill-v2.1.1.zip` містить папку `MEXC-PC-Autofill-Extension` із `manifest.json` на верхньому рівні папки (щоб Chrome не видавав «Файл маніфесту відсутній або нечитабельний» при виборі папки).
