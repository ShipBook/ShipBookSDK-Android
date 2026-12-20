# Shipbook Android examples

- `shop-app` — a small shop app with the Shipbook SDK, used in the "Android crash you can't reproduce" and "the cart is empty after the update" demos

The SDK's own sample app lives in [`app/`](../app) and builds against the SDK source; the examples here use the published `io.shipbook:shipbooksdk` artifact, the same way your app does.

## Crash demo: "the app crashes on one order"

The app lists three orders. Two are deliveries; #4812 is a store pickup, so it has no delivery address. The order screen handles pickup correctly, but **Track order** assumes every order has an address (`order.address!!`) and crashes on #4812. Test only with delivery orders and you'll never see it.

1. Create an app in [console.shipbook.io](https://console.shipbook.io) and put its credentials in `shop-app/local.properties`:
   ```properties
   sdk.dir=/path/to/Android/sdk
   SHIPBOOK_APP_ID=<app id>
   SHIPBOOK_APP_KEY=<app key>
   ```
2. Open `shop-app` in Android Studio (or run `./gradlew installV240Debug`) and start it on an emulator or device.
3. Open **Order #4812** and tap **Track order**. The app crashes.
4. Open the app again. The SDK uploads the crash when the app starts.
5. In the Console, open **Loglytics**: the `NullPointerException` at `OrderActivity.kt` is listed with its sessions. The session's logs show `fulfillment=PICKUP … address=null` right before the crash.
6. With GitHub connected and the app mapped to its repository ([Code Repositories](https://www.shipbook.io/docs/account_preferences/code-repositories)), **Analyze with AI** points to the line, and **Create pull request** opens the fix.

## Alert demo: "the cart is empty after the update"

The app builds as two releases, 2.4.0 and 2.5.0. Release 2.4.0 saves each cart item's quantity as `qty`; 2.5.0 renamed it to `quantity` and can't read a cart saved before the update, so it shows **Your cart is empty**. It logs the error and doesn't crash, and on a fresh install of 2.5.0 the cart works.

1. Set up `shop-app/local.properties` as in the crash demo.
2. In the Console, connect Slack in **Account Preferences**, then add a custom alert to the app (**App Preferences** → **Alerts**) for error logs in app version `2.5.0`: more than 5 in 10 minutes.
3. Install the old release with `./gradlew installV240Debug`. Open **Order #4810**, tap **Buy again**, and check that the item is in the **Cart**.
4. Update the app with `./gradlew installV250Debug`, without uninstalling it first, and open the **Cart**: it's empty.
5. To set off the alert, open the app and its cart six times. `adb shell am start -n io.shipbook.examples.shop/.OrdersActivity --es demoUser lena.becker` opens it as another user. Alerts are checked every 10 minutes.
6. In **Loglytics**, `Could not read the saved cart` is one issue, in version 2.5.0 only. The session's logs show the cart it tried to read, with `"savedBy":"2.4.0"` and `"qty"`, right before the error.

The fix is to keep reading the old name: `item.optInt("quantity", item.optInt("qty", 1))`.
