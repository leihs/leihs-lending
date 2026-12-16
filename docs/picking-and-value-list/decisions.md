# Decisions about the value lists and picking lists

## Context

Printable pages ported from legacy (`app/views/documents`). They match legacy in wording and look, except for the decisions below.

- Value list of a contract
- Value list of selected reservations ("Print selection" on the order page)
- Picking list of a contract

The contract value list also implements https://github.com/leihs/leihs/issues/1531: it reflects which items are still open.

## All pages

- The language is the viewer's, not the borrower's. As legacy.
- Gender forms use the colon, and week numbers follow ISO 8601. Legacy uses slash forms and miscounts weeks.
- All manager roles of the pool have access, including group managers. The borrower has not, unlike on the contract page. As legacy.

## Value lists

- The total is printed once, at the end. In legacy, browsers repeat it on every printed page.

### Contract

- Open and returned items are in separate tables, each with its own total. Open items come first, as their value is the point of #1531. The contract page has it the other way round.
- "No." keeps counting across both tables, so each number is unique on the printout.

### Selected reservations

- Reservations without assigned item are merged per model and end date. Legacy ignores the end date and prints the first one.
- They are valued by the model's costliest borrowable item, as in legacy. Models with only unborrowable items therefore show 0.00, which is accepted as rare.
- Borrower and lender are shown as on the other pages, with contact person and lending party text. Legacy lost the lender's address by accident.
- Serial numbers, package contents and accessories are left out, unlike in the contract value list. As legacy.

## Picking list

- Sections are sorted by date. Legacy uses the order in which the reservations were created.
- Items without shelf show only the room. Legacy prints a trailing slash.
- The header always has borders, and the columns have the widths legacy intended. In legacy, neither works in all cases.

### For the hand over page: picking list of selected reservations

Not implemented yet, as legacy offers it only on the hand over page.

- Only borrowable items count as in stock. Legacy includes retired and unborrowable ones.
