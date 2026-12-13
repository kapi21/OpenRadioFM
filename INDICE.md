# INDICE — OpenRadioFM (estado tras la ordenación, 2026-12-13)

Handoff activo (único): `HANDOFF.md`. Nada se ha borrado: lo reordenado está en `_ARCHIVO/`.
Aviso git: 2 archivos modificados sin commit (`app/build.gradle.kts`, `K706RadioManager.java`); los 3 HANDOFFs movidos figuran como borrados y `_ARCHIVO/` e `INDICE.md` como no rastreados, hasta que se commitee.

## Código vivo (raíz)
`app/`, `gradle/`, `stub-fmradio/`, `tools/`, `docs/` (web GitHub Pages), `.git/`; archivos: `README.md`, `CHANGELOG.md`, `AGENTS.md`, `LICENSE`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradlew(.bat)`, `local.properties`, `*.properties.example`, `.gitignore`, `.gitattributes`.

## Entregables
`_RELEASES/` — 30 APK, de v1b a v5.8.

## Documentación y diseño
- `_DOCS/`, `INFORMES/`
- `_ASSETS/`: logos, iconos y diseños (`design/`, `recursos/`, `Indicador favoritos/`, PNG/SVG sueltos). Separado: `_ASSETS/descompilados/` con `v5_apktool` (smali, ~21.000 archivos), `v5_jadx_out` (~9.000) y `herramientas/` (apktool, jadx, platform-tools). Ignorado por git. Ojo: un comentario en `MTK8259_8667RadioManager.java` cita `_ASSETS/v5_apktool` (ahora `_ASSETS/descompilados/v5_apktool`); no editado.
- `HANDOFF_K706_ROOT.md`: se queda en la raíz porque lo enlaza `README.md`.
- `1.png`–`6.png`: se quedan en la raíz porque son las capturas de `README.md`.

## Ingeniería inversa y root
`magisk/`, `_navradio_pull/`, `_artifacts/`

## Utilidades que se quedan en la raíz
`debug_logs_k706.bat`, `debug_logs_k706 root.bat`, `debug_logs_mt8163.bat`, `debug_logs_qs6.bat` (rutas al `adb` corregidas) y `scratch/` (1 archivo en git).

## Regenerables e IDE
`build/`, `.gradle/`, `.kotlin/`; `.idea`, `.vscode`, `.cursor`, `.continue`.

## `_ARCHIVO/` (movido el 2026-12-13)
- `handoffs-historicos/`: `HANDOFF_5.5_OFFLINE.md`, `HANDOFF_5.5_UNIVERSAL.md`, `HANDOFF_5.6_FUSION.md`.
- `logs-y-capturas/`: `photo_2026-04-22_18-41-08.jpg`, `Italia.txt`, `am-20260420-210221.txt`, `backup_main.txt`, `output.txt`, `openradiomcu.txt`, `openradiomcu2.txt`, `openradiofm_fyt_probe.log`, `test_bin_check.txt`, `radiobrowser_import_batches.sql`, el `.logcat`.
- `iconos/`: `Icons_lucide`, `icons_awesome`, `icons_color`, `icons_google`, `icons_numbers`, `icons_remix`, `icons_tabler` (ignorados por git; el build no los lee).
- `temporales/`: `_DEBUG`, `logs`, `v5`, `_tmp_magisk`.
