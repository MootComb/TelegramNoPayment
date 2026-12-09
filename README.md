# TelegramNoPayment

An Xposed module for **Vector** that blocks premium/gift bots and payment screens in Telegram.

---

## Installation

### Option 1 - Prebuilt APK

1. Download the latest APK from the **Releases** page.
2. Install the APK on your device.
3. Open **Vector** -> **Modules** -> enable **TelegramNoPayment**.
4. In the module settings, select the scope: **Telegram** (`org.telegram.messenger`) or the fork you use.
5. Restart Telegram.

### Option 2 - Build from source

```bash
git clone https://github.com/MootComb/TelegramNoPayment.git
cd TelegramNoPayment
./gradlew assembleDebug
```

The APK will appear in `build/outputs/apk/debug/`

---

## Requirements

- Android with **Vector** - [github.com/byemaxx/Vector-SR](https://github.com/byemaxx/Vector-SR)
- **API 102+** support (`libxposed` API)
- Module activated in Vector with the scope **Telegram** (`org.telegram.messenger` or fork)
- Root (Magisk / KernelSU / APatch)

---

## How it works

The module runs in the Telegram process and:

1. **Hooks `MessagesController.putUser`** to detect bots whose name or username contains blocked keywords (`premium`, `gift`, `прем`, `подар`). Detected ids are stored in `blockedBotIds`.
2. **Hooks `ChatActivity.onCreate` / `onResume`** to close the chat if the opened dialog belongs to a blocked bot. Uses `closeLastFragment(true)` to return to the chat list without closing Telegram.
3. **Hooks `ChatActivity.onPause` / `onDestroy`** to clear `closingBotIds`, so the block works again on the next open.
4. **Hooks `PaymentFormActivity.onCreate` / `onResume`** to close any payment screen (Checkout, PAY RUB, SberPay, Add bank card, Payment info, I accept the terms) via `closeLastFragment(true)`.
5. Optionally (if `HIDE_BOTS = true`) hooks `MessagesController.getDialogs`, `getAllDialogs` and `DialogsSearchAdapter.getItem` to hide blocked bots from the chat list and search.

---

## Configuration

All switches are at the top of `Main.java`:

```java
private static final boolean DEBUG = false;
private static final boolean BLOCK_BOTS = true;
private static final String[] BLOCK_KEYWORDS = {
    "premium", "gift"
};
private static final boolean HIDE_BOTS = false;
private static final boolean FORCE_EXIT_BOT_CHAT = true;
private static final boolean BLOCK_PAYMENTS = true;
```

- `DEBUG` - enable logcat output.
- `BLOCK_BOTS` - master switch for bot blocking.
- `BLOCK_KEYWORDS` - keywords to detect blocked bots (case-insensitive, matched against first name, last name and username).
- `HIDE_BOTS` - hide blocked bots from chat list and search.
- `FORCE_EXIT_BOT_CHAT` - close the chat when a blocked bot is opened.
- `BLOCK_PAYMENTS` - close any payment screen.

---

## Debugging

Module logs are disabled by default. To enable them - in `Main.java` set:

```java
private static final boolean DEBUG = true;
```

Then check logcat:

```bash
adb logcat -s TelegramNoPayment
```

---

## License

See [LICENSE](LICENSE).
