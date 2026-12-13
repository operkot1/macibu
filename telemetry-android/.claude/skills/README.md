# Сторонние скилы для Claude Code

Скилы — инструкции, которые Claude Code подгружает при работе над `telemetry-android`. Код они
не запускают. Скопировано только нужное этому проекту (Compose, тесты, разрешения,
ANR, AGP), плоской раскладкой `<имя>/SKILL.md`.

| Источник | Коммит | Лицензия | Взято |
|---|---|---|---|
| github.com/android/skills (Google) | 3b5552a, 2026-12-08 | Apache-2.0 (`LICENSE-android-skills.txt`) | agp-9-upgrade, jetpack-compose-performance, anr-audit-and-fix, android-permissions-security, android-intent-security, testing-setup, edge-to-edge |
| github.com/skydoves/compose-performance-skills | 1b32f81, 2026-06-17 | Apache-2.0 (`LICENSE-compose-performance-skills.txt`) | 18 скилов: всё, кроме hot-reload/*, using-stability-analyzer-ide-plugin, visualizing-recomposition-cascades, tracing-recompositions-at-runtime, enforcing-stability-in-ci (построены на сторонних плагинах автора; последний сам коммитит и пушит) |

Изменения относительно оригинала (проверка перед коммитом): `edge-to-edge` — не поднимать targetSdk без спроса; `testing-setup` — не добавлять DI-фреймворк без спроса; `using-efficient-effects` — сторонняя библиотека `compose-effects` помечена как опциональная; `auditing-compose-performance` — убран блок про HotSwan. Ссылки внутри скилов вида `../../категория/...` указывают на раскладку исходного репозитория и здесь не открываются.

Не взяты сознательно: `android-cli` (скачивает и запускает скрипт), `android-profiler` (содержит
бинарник `trace_processor`), `r8-analyzer` и `play-policy-insights` (Python-скрипты), а также
скилы для XR, Wear, TV, камеры, платежей, identity — не про этот проект.

Обновление: заново скопировать папки из свежих коммитов источников, перечитать изменения перед
коммитом и поправить таблицу.
