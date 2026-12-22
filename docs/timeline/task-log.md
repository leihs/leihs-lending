# Timeline – task log

## Goal

Timeline of a model in the pool: per-day available quantities per entitlement group and the running reservations as bars. Mock: `docs/timeline/timeline.png`. Its grouping/ordering need not be followed strictly; a first step follows the GraphQL structure (`Model.availabilityChanges`).

## Inbox for user

- Q2: The data starts today (`availabilityChanges`), so the 7 past days show no quantities and no bars (except running ones). Proposal: keep it that way for now, and grey out past days.
- Q3: Entry points. Implemented as proposal: the "Timeline" item in the order edit line menu links to the page in a new tab. OK?
- Q4: Groups' entitled quantity (the "Anzahl" column of the mock) is not in the GraphQL data (`inQuantity` is net of reservations). Proposal: leave it out for now.
- Q7: Soft overbooking (a non-member's reservation allocated to a specific group, see F4) is not marked: the bar just sits in that group's section. Proposal: mark such bars (e.g. outlined) so it is visible that the group's members may miss out.

## Decisions

- D1: Own route `/lending/:pool-id/models/:model-id/timeline` (not a dialog). Why: linkable from several places (order edit, later hand over / take back / inventory).
- D2: Extend `Reservation` with `status`, `returnedDate` and `item { id inventoryCode }`. Why: bar colours and inventory codes as in the mock.
- D3: Overdue bars extend to the end of the range (as legacy). From the date the availability no longer counts them (first change without them, e.g. today + 1 month) the extension is dashed. Why: the return is open, but the numbers free the item after the replacement interval; the date is taken from the GraphQL data, not re-implemented.
- D4: The range is fixed to today − 7 days … today + 3 months. Why: simple; legacy's dynamic end (latest reservation + 1 month, max 1 year) can follow later.
- D5: Order: specific groups before General (quantity rows and bar sections). Within a group bars by start date, end date, user name. Why: inspired by legacy `old_timeline`; the backend delivers reservations in no defined order.
- D6: Bar colours: overdue = red (light red while still blocking, dashed afterwards), handed over = slate grey, approved = green (`success`), submitted = blue (`info`), as the status icons in the orders list. The inventory code badge takes the bar's colour.

## Findings

- F1: `Model.availabilityChanges` gives, per change date (from today), each group's `inQuantity` (general group first) and the running reservations allocated to it. A change holds until the next one.
- F2: A reservation may in theory move between groups across change dates; the page lists it under the first group holding it.
- F4: Group allocation (`shared-clj` `allocations.clj`) processes reservations by `created_at`: own groups first, then General, then other groups with free quantity. So a non-member's reservation can sit in a foreign entitlement group, and a later member's one in General.
- F3: Legacy timeline: `legacy/app/assets/javascripts/components/timeline/`. "Late" = signed, not returned, end date before today; late bars extend to the end of the view.

## Status

- Backend done: `Reservation.status` (enum), `returnedDate`, `item { id inventoryCode }`; spec added to `spec/graphql/models/availability_changes_spec.rb` (passes).
- Frontend done (first step): route `models/:model-id/timeline`, continuous range from today − 7 days to today + 3 months (month select scrolls to the month), week/day header, Total, one row per group, Available, bars per group, legend, "Today" button.
- Feature spec `spec/features/models/timeline_spec.rb`: overdue, ongoing, returned, hand over today, overbooking, future order, beyond range, entitlement group; entry from the order edit line menu. Both specs pass.
- Open: Q2–Q4, Q7.
