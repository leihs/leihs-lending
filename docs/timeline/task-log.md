# Timeline – task log

## Goal

Timeline of a model in the pool: per-day available quantities per entitlement group and the running reservations as bars. Mock: `docs/timeline/timeline.png`. Its grouping/ordering need not be followed strictly; a first step follows the GraphQL structure (`Model.availabilityChanges`).

## Inbox for user

- Q2: The data starts today (`availabilityChanges`), so the 7 past days show no quantities and no bars (except running ones). Proposal: keep it that way for now, and grey out past days.
- Q3: Entry points. Implemented as proposal: the "Timeline" item in the order edit line menu links to the page in a new tab. OK?
- Q4: Groups' entitled quantity (the "Anzahl" column of the mock) is not in the GraphQL data (`inQuantity` is net of reservations). Proposal: leave it out for now.
- T1: Discuss the soft overbooking calculation (F4) in a separate session.

## Decisions

- D1: Own route `/lending/:pool-id/models/:model-id/timeline` (not a dialog). Why: linkable from several places (order edit, later hand over / take back / inventory).
- D2: Extend `Reservation` with `status`, `returnedDate` and `item { id inventoryCode }`. Why: bar colours and inventory codes as in the mock.
- D3: Overdue bars extend to the end of the range (as legacy). From the date the availability no longer counts them (first change without them, e.g. today + 1 month) the extension is dashed. Why: the return is open, but the numbers free the item after the replacement interval; the date is taken from the GraphQL data, not re-implemented.
- D4: The range is fixed to today − 7 days … today + 3 months. Why: simple; legacy's dynamic end (latest reservation + 1 month, max 1 year) can follow later. A known limitation of the prototype; to be revisited after PO discussion.
- D5: Order: specific groups before General (quantity rows and bar sections), sorted by name as the backend allocates them (own groups, General, then other groups by name). Within a group bars by start date, end date, user name. Why: inspired by legacy `old_timeline`; the backend delivers reservations in no defined order.
- D7: Soft overbooking (a non-member's reservation allocated to a specific group, see F4) is marked with an info icon next to the bar's label and a line in its popover ("Not a member of AV-Services: uses its free quota"). The backend delivers `AvailabilityChangeGroup.foreignReservationIds`, from the same memberships as the allocation. Why: simpler than exposing the users' group memberships, and never contradicts the allocation.
- D6: Bar colours: overdue = red (light red while still blocking, dashed afterwards), handed over = slate grey, approved = green (`success`), submitted = blue (`info`), as the status icons in the orders list. The inventory code badge takes the bar's colour.

## Findings

- F1: `Model.availabilityChanges` gives, per change date (from today), each group's `inQuantity` (general group first) and the running reservations allocated to it. A change holds until the next one.
- F2: A reservation may in theory move between groups across change dates; the page lists it under the first group holding it.
- F4: Group allocation (`shared-clj` `allocations.clj`) processes reservations by `created_at`: own groups first, then General, then other groups with free quantity. So a non-member's reservation can sit in a foreign entitlement group, and a later member's one in General.
- F3: Legacy timeline: `legacy/app/assets/javascripts/components/timeline/`. "Late" = signed, not returned, end date before today; late bars extend to the end of the view.

## Status

First prototype done.

- Backend: `Reservation.status` (enum), `returnedDate`, `item { id inventoryCode }`; spec in `spec/graphql/models/availability_changes_spec.rb`.
- Frontend: route `models/:model-id/timeline` (breadcrumb "Timeline"), range today − 7 days … today + 3 months (month select, "Today" button), week/day header, one quantity row per group with its quota, "Total available" with the model's total. Per group a section with one line per bar: user name in the fixed column (jumps to the start date), bar labelled with inventory code and name, popover with period, e-mail and phone. Legend in lifecycle order.
- Feature spec `spec/features/models/timeline_spec.rb`: overdue, ongoing, returned, handed over and approved today, soft and hard overbooking, future order, beyond range, two entitlement groups; entry from the order edit line menu. Both specs pass; `feature-tasks.yml` regenerated.
- Soft overbooking marked (D7); specs not yet re-run after this and the name order (D5).
- Open: Q2–Q4, T1.
