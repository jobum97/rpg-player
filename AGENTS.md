# Pocket RPG

- Test only verified RPG Maker MV and MZ projects. Keep game files, saves, local paths, signing material and test captures out of Git and release assets.
- The owner requested GitHub publication with every version increase. For each new version, increment both Android version fields, add Korean user-facing notes in `docs/releases/v<version>.md`, verify the changes and commit the reviewed files on main.
- Run `.\publish.ps1` from the signing workstation to build, test, sign, push main and the version tag, publish the APK and checksum to jobum97/rpg-player, and compare both downloads. Never replace existing tags or create a new signing key for updates. Report the verified download link or any specific failure.
