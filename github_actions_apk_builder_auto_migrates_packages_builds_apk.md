name: Build Movime Hub APK

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest

    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: 'gradle'

      - name: Normalize packages to com.movime.hub
        run: |
          if [ -f scripts/migrate_packages.sh ]; then
            chmod +x scripts/migrate_packages.sh
            ./scripts/migrate_packages.sh
          fi

      - name: Build Debug APK
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'

      - name: Assemble Debug APK
        run: gradle assembleDebug --no-daemon --stacktrace

      - name: Upload Movime Hub APK Artifact
        uses: actions/upload-artifact@v4
        with:
          name: Movime-Hub-Debug-APK
          path: app/build/outputs/apk/debug/*.apk
          retention-days: 30