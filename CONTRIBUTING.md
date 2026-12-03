# Contributing / Contribuindo

Thanks for helping! / Obrigado por ajudar!

1. Read [CLAUDE.md](CLAUDE.md) (works for humans too), [ARCHITECTURE.md](ARCHITECTURE.md) and
   [shared/protocol/PROTOCOL.md](shared/protocol/PROTOCOL.md).
2. Open an issue before large changes. Security issues: see [SECURITY.md](SECURITY.md) — never public issues.
3. Branch from `main`, small focused commits (Conventional Commits: `feat(android): ...`, `fix(backend): ...`).
4. Every change needs tests (or a documented manual check for hardware-dependent behavior).
5. All UI text goes through localization files (English + Brazilian Portuguese).
6. Protocol changes: update PROTOCOL.md and every client in the same PR.
7. CI must be green: build, tests, lint, secret scan, dependency review.

By contributing you agree your contribution is licensed under the MIT License.

## Local setup
See the component READMEs: [backend](backend/README.md), [windows](windows/README.md),
[android](android/README.md), [website](website/README.md).
