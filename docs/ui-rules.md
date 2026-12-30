# UI rules

These apply to every change to what the user sees: pages, pop-ups, the widget and the notification. Read them before
changing anything in `app/src/main/java/app/deltabudget/ui/`, and go through the list at the end afterwards.

**The first rule: the same job always looks, reads and works the same.** Before making something, find where the app
already does it and do it that way. If a rule here is in the way, change the rule and every place it applies to in the
same commit, never only one place.

`UiRulesTest` checks what a test can check. Do not work around it.

A function within a composable is given on as `{ save() }`, never as `::save`. Compose takes the second for the same each time, and would
go on using what was typed before.

## Use the shared parts

They are in `Parts.kt` (general), `Common.kt` (dates, amounts, payments) and `Motion.kt` (what moves and what is felt). Screens do not use the Material versions
directly. If a part lacks something, extend the part.

| For | Use | Not |
|---|---|---|
| Text that explains what is next to it | `Hint` | `Text` with its own style and colour |
| What is above all groups, or a group that is empty | `Heading` | |
| A page or list with nothing in it yet | `Empty` | `Heading` |
| Payments under a day | `DayHeading` | |
| A small label with a value | `Figure` | |
| The state of things, in one large number | `HeroCard` | `Card` |
| Telling something, perhaps leading to more | `InfoCard` | `Card` |
| Asking the user for something | `QuestionCard` | `Card` |
| One of several choices, or something to change, on a page | `ChoiceCard` | `Card` |
| Rows that belong together, on a page or in a sheet | `Group`, or `group` in a list that can be long, with `GroupRow`, `GroupSwitch` and `GroupBox` | loose rows, a card for each, a `ListItem` without `inGroup` |
| Adding to a list | `AddRow`, last in the group or in its own right above it | a button |
| Removing one in a list | `RemoveButton`, at the end of its row | |
| On or off, several of many, one of many, in a pop-up | `SwitchRow`, `CheckRow`, `RadioRow` | `ListItem` |
| Choosing one, which closes the pop-up | `ChooseRow` | `ListItem` |
| Two to six short choices | `Segments` | `ToggleButton`, `SegmentedButton` |
| Choices in several rows, next to each other | `Option` | a `Box` or `Surface` of its own |
| An amount | `MoneyField`, filled in with `plainMoney` | `OutlinedTextField` |
| Other text | `TextBox`, `SearchField` | `OutlinedTextField` |
| How much of something is used | `UsedBar` | a bar of its own |
| How large something is among others | `ShareBar` | a bar of its own |
| The top of a page | `TopBar` | `TopAppBar` |
| Going between the tabs | `TabBar`, which floats in front of the page. What scrolls ends with `pageEnd()` | `NavigationBar` |
| Going to a page or a step, and back | `Pages` | `AnimatedContent`, `BackHandler` |
| An item of a list that is not a `group` | `part` | `item` |
| A `ListItem` in a `group` that can be tapped | `tappable` | `clickable` |
| Only an icon, for going on to the next | `RoundButton` | `IconButton` |
| A button | `Button`, `OutlinedButton`, `FilledTonalButton` and `TextButton` from `Parts.kt`, which change shape while pressed | those from Material, with the same names |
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
- All rows are in groups. What a group is about is its title. Nothing lies loose on a page, and there is no button for what
  can be a row.
- Rows in a group all start with an icon or emoji, or none of them do. An icon is for one thing only: the same in the
  settings, on a page and in a sheet.
- A setting shows what it is set to. What it means is explained where it is changed.
- The Budget page asks one question at a time, those that decide whether the numbers are right first. How many are left is said below.
- Payments are under their day, except where few days have more than one, as in a category. Then the row says the day.
- What the user has chosen not to see among choices is behind “More”. It comes after the others, so that none of them move.
- Tap a row or card to open what it is about. The whole of it can be tapped, not only its text.
- What one is about opens as a sheet. What is only one question opens as a pop-up. What has a list of its own opens as a
  page.
- A longer task asks one thing at a time, as the setup of recurring payments does. Nothing is saved before the end.

## Buttons

- At most one filled `Button` on a card, sheet or page of the setup: what most people will want. `FilledTonalButton` is for a yes in each row of a list.
- `OutlinedButton` for other things to do. `TextButton` for saying no, for removing, and in pop-ups.
- On a card the filled one is first. In a pop-up, and at the end of a row, it is last. Material does the same.
- Saying no to something the app suggests is "Not now" when it asks again later, and "No" when it does not.
- In a sheet, what can be done with the thing is rows in a `Group`. What most people come for is first,
  corrections are behind “Something wrong?”, and Remove is last in a group of its own.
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
| gift | money received that does not pay back a purchase |
| recurring payment | rent, bills and subscriptions |
| set aside | kept for recurring payments and what is spread, so not part of what is left |
| spread | counts with as much in each of several months, the first part on the day it was paid |
| count | is part of the budget |
| exclude | recorded, but does not count |
| ignore | is not recorded at all |
| essential | what the user has to pay for. Decided for each category (`Category.isEssential`) |
| extras | what is not essential, and could be cut |
| remove | goes away. Never "delete" or "forget" |
| edit | open all of something to change it |
| change | choose another value for one thing |

- Titles, buttons and labels: capital letter only first, and no full stop.
- A single sentence below a title in a row or a field has no full stop. Several sentences all have one. Text in cards,
  pop-ups and headings has one after every sentence.
- Parts of a line are separated by " · ". Quotes are “ ” and the apostrophe is ’.
- An empty list says what is missing, and when it will be there or what to do. It is never blank.

## What counts

- Money received counts only as far as it pays back a purchase that counts. All else is left out until the user says
  otherwise, whichever app told of it. What is left to spend never grows by surprise.
- What is left out is told of (`unexplainedGifts`), except for salary and income without a name.
- A category can say that what is paid in it does not count, or that what is received in it does (`Categorizer.counts`).
  Exclusions go before that, and what the user says about one payment goes before both.
- What two apps have told about is one payment in every list. The other report is in its sheet (`Ledger.reports`).
- One payment can pay back several purchases (`Tx.purchases`). What is left over does not count until it has a purchase.
- What a shop reserved and let go is a refund, so the purchase costs nothing. A new bill is no payment.
- What counts in a month is `Bills.portions`, on every page, so that they add up to the same. `Ledger.net` and `Ledger.cost` are for all of a
  payment, and `Bills.time` for when it counts, or starts to if it is spread.
- A purchase that is spread is under its day with its first part. In the months after it is under “Spread from earlier months”.

## Names

- A payment is shown by `Categorizer.name`, which can be from another app’s report of it, or `Tx.name`, which leaves out who took the payment: “Vipps*Kari Nordmann” is Kari Nordmann. `payee` is
  only for rules and for telling shops apart.
- Nothing is said twice. A notification is shown when it says more than the name and the amount.

## Amounts and dates

- `money(x)` for sums, budgets and limits, in whole kroner. `money(x, ore = true)` for a single payment. One that varies
  is "about" (`Recurring.price`).
- `sign = true` for being ahead or behind and for what is carried over, and nowhere else.
- How long it takes to be back on budget says what it goes by: “at the earliest” without spending anything (`Snapshot.recovery`), or as the user
  usually spends (`Forecast`). The notification and the widget only have room for how long.
- `title()` for a day on its own or in front, and `inSentence()` after other words. They add the year when it is another one.
- A month is always `settings.title(month)`, since it does not have to start on the 1st.

## Colour, size and space

- Colours only from `MaterialTheme.colorScheme` and `colors.xml`, so that they follow the phone and the dark theme.
- The look is Material 3 Expressive (`AppTheme`). A page is `background`, which is tinted. What lies on it is `surfaceBright`, without outlines or
  shadows. `primaryContainer` is only for the `HeroCard`, and `secondaryContainer` for a `QuestionCard`, the circles of icons and emoji, and what is not chosen. What is chosen is `primary`.
  What is not filled of a bar is `trackColor`.
- Green and red (`deltaColor`) are only for money: ahead or behind, received, more expensive, over a limit. `error` is for
  what is wrong or does not work. `tertiary` is for what needs a look.
- Colour never says something alone. A sign, a word or a place says it too.
- Corners only from `MaterialTheme.shapes`, except in bars and circles. The larger the thing, the rounder: `extraLargeIncreased` for a `HeroCard`,
  `extraLarge` for a `QuestionCard`, `largeIncreased` around groups and cards, `large` for fields, and `extraSmall` between the rows of a group.
- In rows and cards an emoji is in an `EmojiCircle`. In choices next to each other it is on its own.
- Text sizes: `displayLarge` in a `HeroCard`, `displaySmall` for the sum of a page, `headlineMedium` for the amount of a
  sheet and the questions of the setup, `titleLarge` for sheets and question cards, `titleMedium` for headings, cards and amounts,
  `bodyLarge` for rows, `bodyMedium` for explaining. Numbers and titles that stand out use the `Emphasized` one.
- 16 dp to the sides on a page, and 24 dp in sheets, in the setup and in a `HeroCard`.
- 4 or 8 dp between what belongs together, 12 dp between fields and choices, 16 dp between parts, 24 dp between questions.
- What can be tapped is at least 48 dp high.

## Motion

- Everything moves by the springs of the theme (`MaterialTheme.motionScheme`), and never by a time in milliseconds. The spatial ones are for what
  moves or changes size or shape. The effects ones, which never go too far, are for colours, fading and amounts.
- Motion shows where something came from or what changed. Nothing moves only to be seen, and nothing keeps moving.
- A page slides in from the side it is on: further right among the tabs, or deeper. Going back is the same the other way, and the page follows the finger.
- A tab is where it was left when coming back to it. Tapping it again goes to its top.
- An amount that changes while it is looked at counts to the new one (`Counting`). The first one is there at once, so that nothing wrong is ever read.
- Bars and graphs fill the first time they are seen (`filling`), and after that move from where they were.
- What opens within a sheet or pop-up makes it grow (`growing`). A button that closes a sheet uses `close`, so that it slides away before anything is done.
- What is pressed gets rounder, or less round if it is a circle.
- What changes in every frame is read where it is drawn (`drawBehind`, `Canvas`, `graphicsLayer`, `shaped`), so that the page is not put together again each time.
- What is worked out from all payments for a page uses `kept` instead of `remember`, so that it is there at once when coming back to the page.

## Touch

- All that can be tapped is felt. An ordinary tap is the lightest (`tapping`), so that the others still mean something. All of it is in `Touch`:
  `pulled` for a sheet that is dragged so far that it closes, `toggled` for on and off, `chose` for another one of a few, `passed` for each day under the finger, and `done` for what is saved or changed.
- The shared parts and the bar with Undo do this by themselves. A screen only does it for something that is not one of them.
- Nothing is told only by what is felt.

## For everyone

- Works with text at 1.5 times the size: rows grow, buttons go on to the next line, `Segments` shrink, and pop-ups scroll. Names of shops end in "…", amounts
  are never cut.
- Icons without text have a description. Emoji and bars next to text that says the same are hidden from screen readers.
- Rows do not move while someone is choosing among them.
- The app works the same when the phone has animations or touch feedback turned off, which Android sees to for all that is in `Motion.kt`.
- What has been typed is kept when the phone is turned (`rememberSaveable`).

## Before you are done

1. Is there already a place in the app that does this? Does it look and read the same?
2. Are only shared parts used, and is `UiRulesTest` passing?
3. Is there one main thing to do, and does each button say what happens?
4. Can the user undo it, or were they asked?
5. Have you looked at it in light and dark, with large text, with an empty list and with a long name?
6. Did a rule, a part or a word change? Then update this page too.
