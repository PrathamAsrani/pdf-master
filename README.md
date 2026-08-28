# PDF Master

An Android app that turns photos into a PDF and reads PDFs. Free, no ads, no
account, and no network permission at all — nothing it holds can leave the
device.

Built from the design handoff in `../design_handoff_pdf_master/`.

## Run it

```bash
./scripts/run.sh          # boots an emulator if needed, builds, installs, launches
./gradlew test            # unit tests
```

Needs JDK 21 and an Android SDK (platform 37, build-tools 37). Point `local.properties`
at your SDK — `sdk.dir=/Users/you/Library/Android/sdk`.

## Layout

```
app/            entry point, navigation host, object graph
core/model      pure Kotlin types (no Android)
core/design     the Industry design system
core/pdf        PDF export, PDF rendering, corner-crop warp
core/data       repositories, storage, settings
feature/home    first run, home, search, file actions, settings, about
feature/reader  reading a PDF
feature/scan    camera, crop, arrange, export
store/          Play Store art sources + render.sh
```

`../CLAUDE.md` holds the architecture rules and the product invariants.
`RELEASE.md` is the Play Store runbook.
