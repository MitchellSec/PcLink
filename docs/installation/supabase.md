# PostgreSQL on Supabase / PostgreSQL no Supabase

The backend can use a free Supabase project as its database. Supabase only replaces PostgreSQL: the backend
itself (REST + persistent WebSocket) still runs on an always-on host (see the free deployment guide).

O backend pode usar um projeto gratuito do Supabase como banco. O Supabase substitui apenas o PostgreSQL: o
backend (REST + WebSocket persistente) continua rodando num host sempre ligado.

## Project / Projeto
| | |
|---|---|
| Project | `pclink` (ref `gkxhmftcrhachaqgsmyc`), region `sa-east-1` (São Paulo), free plan |
| Database | `postgres`, schema **`pclink`** |

## Why a dedicated schema / Por que um schema próprio
Supabase publishes the `public` schema through its REST Data API, reachable with the public *anon* key.
PC Link tables (users, password hashes, tokens, devices) must never be reachable that way, so they live in
the `pclink` schema, which the Data API does not expose. The schema was created with access for `postgres` only:

O Supabase expõe o schema `public` pela Data API REST, acessível com a chave *anon* pública. As tabelas do
PC Link nunca podem ficar acessíveis assim, por isso ficam no schema `pclink`, que a Data API não expõe:

```sql
create schema if not exists pclink authorization postgres;
revoke all on schema pclink from public, anon, authenticated;
```

Never add `pclink` to *Settings → Data API → Exposed schemas*. Optionally turn the Data API off entirely: PC Link
does not use it. / Nunca adicione `pclink` aos schemas expostos; se quiser, desligue a Data API.

## Connect the backend / Conectar o backend
1. Dashboard → Project Settings → Database → **Reset database password**. Store it only in your secret manager or
   the server's environment, never in git. / Guarde a senha só no ambiente do servidor, nunca no git.
2. Dashboard → **Connect** → *Session pooler* (works over IPv4; the direct host is IPv6-only on the free plan).
   Copy the host, e.g. `aws-0-sa-east-1.pooler.supabase.com`. Do not use the transaction pooler (port 6543).
3. Set these environment variables on the backend host:

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://<session-pooler-host>:5432/postgres?currentSchema=pclink&sslmode=require
SPRING_DATASOURCE_USERNAME=postgres.gkxhmftcrhachaqgsmyc
SPRING_DATASOURCE_PASSWORD=<the password from step 1>
SPRING_FLYWAY_SCHEMAS=pclink
```

On first start Flyway creates the tables and `flyway_schema_history` inside `pclink`.
Na primeira execução o Flyway cria as tabelas dentro de `pclink`.

## Verified / Verificado (2026-12-03)
* `V1__initial_schema.sql` applied cleanly on this project's PostgreSQL 17 inside a rolled-back transaction
  (`search_path = pclink`); the schema was left empty for Flyway.
* Supabase security advisor: no findings.

## Limits / Limites
At the time of writing, free projects have 500 MB of database storage and are paused after a week without
activity; a running backend keeps it active. The planned retention jobs (telemetry snapshots 7 days, audit logs
90 days) are not implemented yet, so watch the database size until they are.
