# Mulle – Android Kortspel

Komplett Android-projekt i Kotlin & Jetpack Compose för den svenska fängelsevarianten av **Mulle** (två kortlekar, 104 kort, Mulle, Tabbe, Byggen/Paketering, Båt-varning, Bot-AI, Statistik/Hundraklubben samt Online Multiplayer via Firebase).

---

## Steg 1: Kompilera till APK via GitHub (utan Android Studio)

1. Skapa ett gratis konto på [github.com](https://github.com) och skapa ett nytt repository (t.ex. `mulle-kortspel`).
2. Packa upp den här ZIP-filen och ladda upp **alla filer och mappar** (inklusive den dolda mappen `.github/workflows/build.yml`) till ditt repository.
3. Klicka på fliken **Actions** i ditt repository på GitHub.
4. GitHub bygger nu automatiskt din app på ~2–3 minuter. När bygget blir grönt klickar du på körningen och laddar ner **Mulle-Kortspel-APK** längst ner under *Artifacts*.
5. Packa upp och installera `app-debug.apk` på din Android-telefon!

---

## Steg 2: Aktivera Online Multiplayer (Firebase – valfritt)

Appen fungerar direkt mot bottar utan konfiguration. För att spela online med vänner via 4-siffrig rumskod:

1. Gå till [console.firebase.google.com](https://console.firebase.google.com) och skapa ett gratis projekt.
2. Lägg till en **Android-app** i projektet med paketnamnet: `se.mulle.kortspel`
3. Ladda ner filen `google-services.json` och lägg den i mappen `app/` (alltså `app/google-services.json`).
4. Gå till **Build → Realtime Database** i Firebase-konsolen, klicka på **Create Database** (välj Europa/Belgium) och starta i **Test mode**.
5. Ladda upp `app/google-services.json` till ditt GitHub-repository – GitHub Actions bygger automatiskt en ny APK med onlinestöd!
