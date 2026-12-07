# Missing backend pieces for "Edit order"

## Swap user

`swapOrderUser(id, userId, delegatedUserId)` is complete and has specs. The
frontend dialog (`swap_user_dialog.cljs`) still needs the following.

### 1. Delegation members

When the new user is a delegation, `delegatedUserId` is required and must be a
member (`delegations_users`). The schema has no way to list the members.

Proposal: a `delegationMembers` field on `User`, empty for normal users:

```clojure
:User {:fields {...
                :delegationMembers {:type (list (non-null :User))
                                    :resolve :users}}}
```

Resolved by `users/get-multiple`, which also takes the parent `{:keys [id]}` and
joins `delegations_users` on `delegation_id`. Enabled members only (see 3).

Frontend stub: `edit.data/delegation-members` offers the delegation's
responsible user (`delegatorUser`) as the only member.

### 2. Current delegated user

Neither `Order` nor `Reservation` exposes the delegated user, so the edit page
and the dialog can show neither the current one nor pre-select it.

Proposal: `delegatedUser` on `Order` (and `Contract`), resolved via the existing
`reservations/delegated-user-id`.

Frontend stubs: the page title shows a placeholder name
(`edit.data/delegated-user`) in braces; the dialog pre-selects the first member.

Note: `Order.user` can't reuse the `:user` resolver for this, since
`users/get-one` reads the id from the parent row and would return the orderer
again. It needs its own resolver key (e.g. `:delegated-user`).

### 3. Deactivated users in the search

`users(term)` returns users with `account_enabled = false`; the mutation then
fails with 422 "User is deactivated".

Proposal: either filter them out in `users/get-multiple`, or expose
`accountEnabled` on `User` so the search can show them disabled.

Frontend: deactivated users are listed and only fail on save.

### 4. Truncated user search

`users(term)` returns at most 20 users, unordered, without a total count. With
more matches, an arbitrary 20 are listed and the right user may be missing,
with no hint that the list is truncated.

Proposal: order by `lastname, firstname`, and either return a `totalCount`
(like `OrderList`) or fetch 21 rows so the frontend can tell the list is
truncated.

Frontend: lists the 20 hits as they come.
