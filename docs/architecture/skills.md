# Skills used by PC Link (verified 2026-12-03)

| Source | Status | How it is used |
|---|---|---|
| [pbakaus/impeccable](https://github.com/pbakaus/impeccable) (Apache-2.0) | Already installed user-wide (`impeccable` skill) | Website design/critique; visual principles for apps |
| [anthropics/skills](https://github.com/anthropics/skills) — frontend-design | Already installed user-wide (`frontend-design`) | Website direction |
| [obra/superpowers](https://github.com/obra/superpowers) (MIT) | Installed user-wide (test-driven-development, systematic-debugging, verification-before-completion) | Dev workflow |
| [chrisbanes/skills](https://github.com/chrisbanes/skills) (Apache-2.0) @53184a3 | Vendored: compose-animations, compose-component-design, compose-performance, compose-state-and-effects, compose-ui-testing-patterns, kotlin-concurrency-and-flow, kotlin-api-design | Android |
| [wenubey/claude-android-skills](https://github.com/wenubey/claude-android-skills) (MIT) @0032d9c | Vendored: wnb-compose-animation, wnb-compose-ui-test, wnb-viewmodel-test, wnb-viewmodel-udf. **Skipped** wnb-koin-feature-module (we use Hilt) | Android |
| [trailofbits/skills](https://github.com/trailofbits/skills) (CC-BY-SA-4.0) @149d7b2 | Vendored as `tob-sharp-edges`, `tob-differential-review` (markdown only; agent/asset files removed). Others (static-analysis, supply-chain-risk-auditor with Python scripts) not vendored — install the plugin from the marketplace if needed | Security reviews |

Review performed: all vendored skill folders contain only Markdown (no scripts, hooks or executables);
each keeps its upstream LICENSE file. Vendored skills are not modified except the ToB `name:` prefix.
Project-specific skills: `.claude/skills/pclink-*`.
