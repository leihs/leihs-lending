# Timeline – task log

## Goal

Timeline of a model in the pool: per-day available quantities per entitlement group and the running reservations as bars. Mock: `docs/timeline/timeline.png` (not to be followed strictly).

## Inbox for user

(empty)

## Decisions

- D1: Own route `/lending/:pool-id/models/:model-id/timeline`, not a dialog. Why: linkable from several places.
- D2: `Reservation` extended with `status`, `returnedDate`, `item { id inventoryCode }`. Why: bar colours and inventory codes.
- D3: Overdue bars extend to the end of the range (as legacy), dashed from the first change no longer counting them (F1). Why: the return is open, but the numbers free the item after the replacement interval.
- D4: Range today − 7 days … latest end of the reservations not late + 1 month, within today + 3 months … + 1 year (as legacy). Later ones counted in a note. Why: the backend delivers all future reservations (F5).
- D5: Specific groups before General, by name, as allocated (F4); within a group by start date, end date, user name. Why: as legacy `old_timeline`; the backend's order is undefined.
- D6: Bar colours as the orders list's status icons: overdue red (light while blocking, dashed after), handed over slate, approved green, submitted blue; the inventory code badge takes the bar's colour.
- D7: A non-member's reservation in a group's quota (F4) gets an info icon and a popover line, from `AvailabilityChangeGroup.foreignReservationIds`. Why: never contradicts the allocation.
- D8: Legend order: handed over, approved, submitted, overdue, "overdue, no longer counted"; the last two only when present.
- D9: List layout, first column: short start date (blank when same as above), user name, "5×" for consecutive reservations of a user with the same start date; styled as a link to the start date.
- D10: "Total borrowable: n" in the header, also next to "Total available" (sum of the quotas).
- D11: Toggle "list" (D9) / "compact" (bars packed into lanes per group; a lane is busy until the end of a bar or its label). Why: a model can have 300 items.
- D12: Layout kept in the URL (`?layout=compact`), default "list".
- D13: The order line menu links with `?highlight=<the line's reservation ids>`; the timeline scrolls there and gives those bars a blue glow (others not dimmed). Why: most visits come from an order.
- D14: Overview strip: whole range scaled to the width, density per day, overbooked red, fully booked amber, highlights marked, frame of the view (draggable, keyboard). Why: orientation in long ranges.
- D15: The 7 past days stay, hatched (`bg-hatched`, as the booking calendar). Why: overdue and started reservations in context; the data starts today.
- D16: Only entry point for now: the order edit line menu (new tab, D13). Links from hand over, take back, inventory once those exist in lending.
- D17: Group quota computed in the frontend (`inQuantity` + allocated reservations), shown under "max.". Why: same source as the allocation.

## Findings

- F1: `Model.availabilityChanges`: per change date (from today) each group's `inQuantity` and its allocated running reservations; a change holds until the next one.
- F2: A reservation may move between groups across changes; it is listed under the first group holding it.
- F3: Legacy: `legacy/app/assets/javascripts/components/timeline/`. "Late" = signed, not returned, end date before today.
- F4: Allocation (`shared-clj` `allocations.clj`) by `created_at`: own groups, General, then other groups with free quantity.
- F5: The backend delivers all running reservations of the model in the pool, without date limit. Pre-existing: `model(id:)` is not pool-scoped.

## Status

Prototype complete (D1–D17); frontend split into `components/` (`grid`, `bars`, `overview`, `toolbar`) and `data.cljs`.

- Specs: `spec/graphql/models/availability_changes_spec.rb`, `spec/features/models/timeline_spec.rb` (3 scenarios, incl. labels, legend, past days, overview navigation, highlight); both pass, `feature-tasks.yml` regenerated.
- Possible next: search by name / inventory code with previous/next jumps.
