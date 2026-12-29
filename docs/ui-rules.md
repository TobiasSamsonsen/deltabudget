# UI rules

These apply to every change to what the user sees: pages, pop-ups, the widget and the notification. Read them before
changing anything in `app/src/main/java/app/deltabudget/ui/`, and go through the list at the end afterwards.

**The first rule: the same job always looks, reads and works the same.** Before making something, find where the app
already does it and do it that way. If a rule here is in the way, change the rule and every place it applies to in the
same commit, never only one place.

`UiRulesTest` checks what a test can check. Do not work around it.

## Use the shared parts

They are in `Parts.kt` (general) and `Common.kt` (dates, amounts, payments). Screens do not use the Material versions
directly. If a part lacks something, extend the part.

| For | Use | Not |
|---|---|---|
| Text that explains what is next to it | `Hint` | `Text` with its own style and colour |
| A heading in a list, and an empty list | `Heading` | |
| Payments under a day | `DayHeading` | |
| A small label with a value | `Figure` | |
| The state of things, in one large number | `HeroCard` | `Card` |
| Telling something, perhaps leading to more | `InfoCard` | `Card` |
| Asking the user for something | `QuestionCard` | `OutlinedCard` |
| One of several choices, or something to change, on a page or sheet | `ChoiceCard` | `OutlinedCard` |
| Adding to a list | `AddRow`, last in the list or right above it | a button |
| On or off, in a list | `SwitchItem` | |
| On or off, several of many, one of many, in a sheet or pop-up | `SwitchRow`, `CheckRow`, `RadioRow` | `ListItem` |
| Choosing one, which closes the pop-up | `ChooseRow` | `ListItem` |
| Two to six short choices | `Segments` | `SegmentedButton` |
| An amount | `MoneyField`, filled in with `plainMoney` | `OutlinedTextField` |
| Other text | `TextBox`, `SearchField` | `OutlinedTextField` |
| How much of something is used | `UsedBar` | a bar of its own |
| How large something is among others | `ShareBar` | a bar of its own |
| Buttons next to each other | `Buttons` | `Row` |
| Asking for something with a button to save it | `Popup` | `AlertDialog` |
| Changes that take effect at once | `DonePopup` | `AlertDialog` |
| Choosing from a list | `ListPopup` | `AlertDialog` |
| Confirming that something is removed | `ConfirmRemove` | `AlertDialog` |
| Everything about one thing | `Sheet`, with `SheetTop` first | `ModalBottomSheet` |

## Pages

- A page answers one question. What answers it is at the top, and only one thing on it is the largest.
- Order on a page: the state of things, what the app asks about, what is coming, then the list.
- A page opened from a tab has a back arrow and the name of what was tapped. The tab stays selected.
- Tap a row or card to open what it is about. The whole of it can be tapped, not only its text.
- What one is about opens as a sheet. What is only one question opens as a pop-up. What has a list of its own opens as a
  page.
- A longer task asks one thing at a time, as the setup of recurring payments does. Nothing is saved before the end.

## Buttons

- At most one filled `Button` on a card, sheet or page of the setup: what most people will want.
- `OutlinedButton` for other things to do. `TextButton` for saying no, for removing, and in pop-ups.
- On a card the filled one is first. In a pop-up, and at the end of a row, it is last. Material does the same.
- Saying no to something the app suggests is "Not now" when it asks again later, and "No" when it does not.
- In a sheet, all that can be done with the thing is together at the bottom, with Remove last.
- A value that is chosen in another pop-up, such as a day, is a full-width `OutlinedButton` that shows the value.

## Pop-ups

- The title is the question ("Which one is it?") or the task ("Edit the category"). It is never only "Edit". From the
  settings it is the name of the setting.
- "Add a …" for a new one and "Edit the …" for one that is there. The button is then "Add" or "Save".
- The button says what happens, in the words of the title: "Remove Rent?" has "Remove". Never "OK" or "Yes".
- Cancel comes before it. Removing the thing itself is a `TextButton` below the fields, and not next to Save.
- What is wrong with a field is said at the field. Save is off until all is valid.
- If a change affects what is left to spend, the pop-up says from what to what before it is saved (`LeftNow`).

## Undo or confirm

- What can be undone happens at once, with Undo in the bar at the bottom. It does not ask first.
- What cannot be undone asks first, and says what is lost.
- What the app does by itself can be corrected by the user, from where it shows.

## Text

- Plain words that someone who does not know the app understands, in British English. No jargon and no contractions.
- Say what it means for the user, not how it works inside.
- These words always mean the same:

| Word | Means |
|---|---|
| payment | anything recorded, both paid and received |
| purchase | a payment that can be paid back |
| recurring payment | rent, bills and subscriptions |
| set aside | kept for recurring payments, so not part of what is left |
| count | is part of the budget |
| exclude | recorded, but does not count |
| ignore | is not recorded at all |
| remove | goes away. Never "delete" or "forget" |
| edit | open all of something to change it |
| change | choose another value for one thing |

- Titles, buttons and labels: capital letter only first, and no full stop.
- A single sentence below a title in a row or a field has no full stop. Several sentences all have one. Text in cards,
  pop-ups and headings has one after every sentence.
- Parts of a line are separated by " · ". Quotes are “ ” and the apostrophe is ’.
- An empty list says what is missing and when it will be there. It is never blank.

## Amounts and dates

- `money(x)` for sums, budgets and limits, in whole kroner. `money(x, ore = true)` for a single payment. One that varies
  is "about" (`Recurring.price`).
- `sign = true` for being ahead or behind and for what is carried over, and nowhere else.
- `title()` for a day on its own or in front, and `inSentence()` after other words. They add the year when it is another one.
- A month is always `settings.title(month)`, since it does not have to start on the 1st.

## Colour, size and space

- Colours only from `MaterialTheme.colorScheme` and `colors.xml`, so that they follow the phone and the dark theme.
- Green and red (`deltaColor`) are only for money: ahead or behind, received, more expensive, over a limit. `error` is for
  what is wrong or does not work. `tertiary` is for what needs a look.
- Colour never says something alone. A sign, a word or a place says it too.
- Corners only from `MaterialTheme.shapes`, except in bars.
- Text sizes: `displayMedium` in a `HeroCard`, `displaySmall` for the sum of a page, `headlineMedium` for the amount of a
  sheet and the questions of the setup, `titleLarge` for sheets and question cards, `titleMedium` for headings, cards and amounts,
  `bodyLarge` for rows, `bodyMedium` for explaining.
- 16 dp to the sides on a page, and 24 dp in sheets, in the setup and in a `HeroCard`.
- 4 or 8 dp between what belongs together, 12 dp between fields and choices, 16 dp between parts, 24 dp between questions.
- What can be tapped is at least 48 dp high.

## For everyone

- Works with text at 1.5 times the size: rows grow, buttons go on to the next line, `Segments` shrink, and pop-ups scroll. Names of shops end in "…", amounts
  are never cut.
- Icons without text have a description. Emoji and bars next to text that says the same are hidden from screen readers.
- Rows do not move while someone is choosing among them.
- What has been typed is kept when the phone is turned (`rememberSaveable`).

## Before you are done

1. Is there already a place in the app that does this? Does it look and read the same?
2. Are only shared parts used, and is `UiRulesTest` passing?
3. Is there one main thing to do, and does each button say what happens?
4. Can the user undo it, or were they asked?
5. Have you looked at it in light and dark, with large text, with an empty list and with a long name?
6. Did a rule, a part or a word change? Then update this page too.
