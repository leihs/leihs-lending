# leihs-lending

See `README.md` → **Backend Guidelines** for full detail. Key rules:

## Backend

- Clojure style: follow the [Clojure Style Guide](https://guide.clojure.style) unless a rule here says otherwise.
- No side effects in `let` bindings (also `p/let` in the frontend): never bind them to `_`, e.g. `_ (execute! ...)`. Run them in the body, nesting a further `let` if later bindings depend on them; for promises use `p/then`.
- Resolver signature: `[{{tx :tx pool-id :pool-id user :authenticated-entity} :request} args value]`
- Resource modules: one file per domain in `resources/`. Use `get-one` / `get-multiple` as canonical names for fetchers.
- Queries: build on the resource's `base-sqlmap` whenever possible (also across resources, e.g. `items/base-sqlmap` in a subquery) instead of ad-hoc `select`/`from`.
- Registry: flat kebab-case keyword → fn maps in `graphql/queries.clj` and `graphql/mutations.clj`. Keys must be `get-one`/`get-multiple` only — combine logic for different parent contexts (e.g. `order_id` vs `reservation_ids`) inside one function rather than adding new keys.
- Resolver wrappers (innermost → outermost): kebab-case → camelCase → error. Never add try/catch inside resolvers.
- Today: use `leihs.core.time-zone/today` (settings time zone), never Postgres `CURRENT_DATE`.
- Errors: `(throw (ex-info "msg" {:status 403}))` — never return nil for failures
- Pool scoping: every query/mutation taking ids checks in its own SQL that they belong to the request's `:pool-id` (`inventory_pool_id`) — via `base-sqlmap pool-id` or the resource's `get-in-pool` (404 when missing). Never take `poolId` as an arg. Each such field gets a spec: id from another pool → 404. Exception: exclusion-only args (e.g. `excludeReservationIds`) need no check, as the query is already pool-scoped.
- Mutations: scope writes by `pool-id`; throw 404 when given ids don't all match. Derive context (order, status) from the rows rather than taking extra args like `orderId`.
- Two GraphQL endpoints: `/lending/graphql` (root, no auth) and `/lending/:pool-id/graphql` (pool-scoped, auth required). Default to pool schema.
- Schema: custom scalars `UUID`, `NonEmptyString`; non-null via `(non-null :Type)`; field resolvers inline via `:resolve :key`
- HoneySQL: minimize `[:raw "..."]` and `[:cast ...]`; prefer the DSL (subqueries as maps, `[:any ...]`, etc.). Avoid casts in resolvers — use GraphQL scalars to parse args into the right JVM type (e.g. `:Date` → `LocalDate`) so next.jdbc binds them correctly without explicit casting.
- Naming `!`: only for fns that write (DB, atoms, mail) and for `assert-*!` validators. Read-only lookups that may throw get no `!` (e.g. `get-editable`, `resolve-record`).
- Comments: use docstrings (`"..."` between fn name and args), not line comments (`;`)
- Shared code: before adding cross-app domain queries (e.g. category descendents), check `shared-clj` (`leihs.core.*`); add there rather than per app.
- Item terms: **lendable** (`items/where-lendable`: responsible pool, not retired, not in a package; incl. unborrowable — for search/add/swap) vs **borrowable** (`items/where-borrowable`: lendable + `is_borrowable` — what availability counts). Use only these two names; compose filters from them.
- HTML pages (non-GraphQL): resource-tied pages go in `html/`, one namespace per page (e.g. `html/contracts.clj`, fn named after the action like `show`), mirroring `resources/`'s one-file-per-domain split. Cross-cutting pages (`sign_in.clj`, `home.clj`, `graphiql.clj`) stay at the `server/` top level. Use `hiccup2.core` + a manual `"<!DOCTYPE html>"` string; do resource-dependent auth (e.g. ownership checks) in the handler itself, not via `authorize/wrap` (pool-role only).

## Frontend

- Never modify the vendored components in `src/leihs/lending/client/components/ui/` (coming from https://ui.shadcn.com/), except those in the `customized` subfolder
- When adding a new component from shadcn, run e.g. `npx shadcn@latest add checkbox` (replace "checkbox" with the wanted component).

## Specs

- Do not edit `cider-ci/generators/feature-tasks.yml` by hand, but generate it with the `cider-ci/generators/bin/feature-tasks-create` script
