# Delta Budget

An Android app that reads payment notifications from Bulder and Vipps and always shows how far ahead of or
behind your budget you are, in a permanent notification and a widget.

- **Per day**: a whole day's budget is added at midnight. **Continuous**: it is added every 15 minutes.
- Money received counts only as far as it pays back a purchase, on Vipps, by bank transfer or as a refund. Gifts do not
  count, and the app tells about each one, so that you can count it or choose a purchase. Salary is left out without
  asking. Gifts, and salary and other income, can be turned on.
- Money received is linked to the purchase it pays back, when the amount makes that clear. Otherwise the app
  asks, or you pick people from the purchase, searching by name or amount. It then counts on the day of the
  purchase, and not at all if the purchase is excluded.
- One payment can pay back several purchases. If someone pays more than a purchase cost, the app asks what the rest was
  for, and suggests two or three that come to the same together.
- Paybacks are shown as part of the purchase, which counts, also in its category, as what you paid yourself.
- Mark a purchase as shared to see what you are still owed.
- Spread a large purchase over up to 24 months. A part of it counts in each, and is set aside from the start of the month, so
  that one washing machine does not leave you behind for weeks.
- Every payment gets a category by its shop. Several hundred Norwegian shops and chains are known. Change it for only
  one payment, or always for that shop or person.
- The Spending tab shows what each month went to, compared with your usual month, with a limit per category if
  you want one. Categories can be renamed, added and merged, and those you seldom use kept behind “More”.
- Choose for each category whether what you pay in it counts, and whether what you receive in it does.
- Split a payment by typing the part that was for something else (45+39,90) and tapping its category. The rest
  stays. This also works from the notification, without opening the app.
- Recurring payments: what subscriptions and bills cost, when they come, what is still to come this month and what
  is left after them. Tells about new prices and ones that have stopped. Mark a payment as repeating, add one by hand,
  or confirm those the app has noticed.
- A setup that asks one thing at a time: rent, what the app has found, other bills, and whether the budget is meant to
  cover them or is to be a new one. Nothing has to have been paid yet: what you type in is added on its day, and a notification about it
  takes its place, after asking if it is not clear.
- Everything about it can be put right: say that a payment is or is not the one, mark it as paid, skip it once, or
  change the price. What you say goes before what the app thinks, and most of it can be undone.
- One that is paid early or late counts for the time it is meant for, such as an invoice for December paid in November.
- Can I afford it? Type a price to see what is left after it, and when you would be back on budget: as you usually spend, with half of
  the extras, with only essentials, or without spending anything. You choose which categories are essential, and see what the others
  come to.
- Any period works, such as every two weeks or every year. For long ones a little is set aside each month.
- The budget sets recurring payments aside from the start of the month, so that rent or a bill does not make the
  delta fall when it comes. Only a price that differs from what was expected does. Can be turned off.
- What is left of a month, or overspent, carries over to the next. Months can start on payday.
- The balance in Bulder's messages is used to find payments there was no notification about. Purchases that the bank
  rounds up to save the difference are recognised, and left out of it.
- Asks if a purchase was paid with savings when about as much came into the account around the same time. If it was, it
  does not count.
- Add payments by hand, also for earlier days, and correct them later. Removing a payment can be undone.
- The Budget page tells when a category is close to its limit, and when it is time for a backup.
- Search, totals per shop, backup to a file and export to a spreadsheet.
- Can save a backup every week in a folder you choose. The last five are kept, and nothing else in the folder is touched.
- Exclude single payments, or always exclude by name or exact amount (rent). All rules, for reading, ignoring and
  excluding, are in one list.
- A payment reported by both the bank and Vipps within 10 minutes is counted and shown once. Open it to see the other report.
- Works with any app that posts payments: tap the amount and the name in a notification, and choose words that
  tell paid from received. New ones like it are then read the same way. Bulder, Vipps and Google Wallet have
  presets.
- Someone asking for money is not a payment, and is not recorded. Neither is a new bill. To ignore other kinds, tap a notification,
  choose Ignore and tap the keywords.
- Suggests how to read notifications of a kind it has not seen, also by comparing them with others from the same
  app. Clear ones are put under "Needs a look" with everything filled in, to confirm or correct. Rules can be
  edited later.
- Recent notifications from the chosen apps are kept for 45 days, and are not part of backups.
- Notifications that mention money but are unclear are listed under "Needs a look" instead of guessed at.
- Every month is kept, with the budget it had, which can be corrected later, as can the first day that counts: how it ended compared with the others, and a graph of how far ahead
  or behind you were each day. Choose between six kinds of graph, and tap a day to
  see what was paid.
- The app has no internet permission and is left out of cloud backups.

## Install

Needs Android 12 or later. Download the APK from
[the latest release](https://github.com/TobiasSamsonsen/deltabudget/releases/latest) and open it on the phone.

Then set a budget and allow notification access. Android blocks that switch at first for apps that are not from
a store: App info > menu > Allow restricted settings.

## Build

    ./gradlew assembleRelease
    adb install app/build/outputs/apk/release/app-release.apk

### Signing key

Releases are signed with the key that these two lines in `~/.gradle/gradle.properties` point to. Without them
the debug key is used, and the result cannot update an installed release.

    deltaBudget.storeFile=/path/to/deltabudget-release.jks
    deltaBudget.password=...

To make the key file again from the password manager entry, save the texts after `KEY=` and `CERT=` in its note
as `key.b64` and `cert.b64`. Then run this, giving the password of the entry when asked for one:

    base64 -d key.b64 | openssl pkcs8 -inform DER -nocrypt -out key.pem
    base64 -d cert.b64 | openssl x509 -inform DER -out cert.pem
    openssl pkcs12 -export -inkey key.pem -in cert.pem -name deltabudget -out deltabudget-release.jks

## Code

| File | |
| --- | --- |
| `Parser.kt` | Notification text to payment, exclusions and duplicates |
| `Spots.kt` | Finds the values the user pointed at in new notifications |
| `Suggest.kt` | How to read a notification of an unknown kind |
| `Preset.kt` | The kinds of notification that work from the start |
| `Budget.kt` | The budget calculation |
| `Ledger.kt` | Paybacks, sharing, search and totals per shop |
| `Categories.kt` | The categories, and which shops belong in them |
| `Counting.kt` | Whether payments count, going by their categories |
| `Spending.kt` | What the money went to, splitting and comparing |
| `Recurring.kt` | Rent, bills and subscriptions: when they come and which payments are theirs |
| `SetAside.kt` | Makes room for them in the budget, and for purchases that are spread |
| `Setup.kt` | What the answers in the setup lead to |
| `Forecast.kt` | What you usually spend, and when you are back on budget |
| `Fixes.kt` | What the user can put right about recurring payments, which goes before what the app thinks |
| `Planned.kt` | Payments that are added on their day without a notification |
| `Gaps.kt` | Missed payments, small savings and purchases paid with savings, from the balance |
| `Backup.kt` | Backup and spreadsheet formats |
| `AutoBackup.kt` | The weekly backup, and the folder it is saved in |
| `PaymentListener.kt` | Receives the notifications |
| `Surfaces.kt` | Notification, widget and the 15 minute tick |
| `Repo.kt` | Storage |
| `ui/` | The app itself |

If a notification is read wrongly, add its text to `ParserTest.kt` and adjust the phrases in `Parser.kt`.
If a shop is missing or in the wrong category, change the lists in `Categories.kt`.

## License

[MIT](LICENSE)
