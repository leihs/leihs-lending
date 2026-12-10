# Contracts list – backend TODO

What the backend still needs to provide for the contracts list frontend
(`src/leihs/lending/client/routes/pools/contracts/`). See the mock
`contracts-list.png` and the legacy implementation
(`legacy/app/models/contract.rb`, `legacy/app/controllers/manage/contracts_controller.rb`).

## 1. `contract(id:)` query

The items popover on the "Gegenstände" column (as in orders and visits)
loads the reservations lazily via a single-entity query. There is none for
contracts yet.

```graphql
contract(id: UUID!): Contract
```

- Registry key `:contract` → `contracts/get-one` in `graphql/queries.clj`.
- `contracts/get-one` currently has the signature `[tx contract-id pool-id]` and
  is used by `html/contracts.clj`. Turn it into a resolver (and keep a
  non-resolver variant for the HTML page, or adapt the caller); build it on
  `base-sqlmap`.
- Pool scoping: id from another pool → 404 (with spec).

Frontend then queries `contract(id) { reservations { id quantity startDate endDate model { name } option { name } } }`
and passes `ItemsPopover` a `use-items` hook like orders/visits do.

## 2. Search term

`apply-filters` only matches `compact_id`, `purpose` and `note`. Legacy
(`Contract.search`) splits the term into words and matches each word against:

- contract: `compact_id`, `purpose`
- user and delegated user: `login`, `firstname`, `lastname`, `badge_id`
- model: `manufacturer`, `product`, `version`
- option: `product`, `version`
- item: `inventory_code`
- order: `purpose`

At least the user's name should be searchable, since the name is the most
prominent column in the list.

## 3. End date filter is not inclusive

`end-date` is a `Date`, but it is compared to the timestamp `created_at`
(`created_at <= end-date`), i.e. to midnight at the start of that day. Contracts
created on the end date are therefore excluded. Use
`created_at < end-date + 1 day` instead (spec: contract created on the end date
is listed).

## 4. Aggregates on `Contract` (optional, performance)

To compute "Gegenstände" and "Dauer" the list currently fetches all
reservations of every contract (one `reservations` resolver call per row). Like
`Visit.quantity`, provide them computed in SQL:

- `quantity: Int!` – sum of `reservations.quantity`
- `maxDuration: Int` – longest single reservation in days, inclusive
  (`max(end_date - start_date + 1)`), as legacy's `getMaxRange`

Then the list query no longer needs `reservations`.
