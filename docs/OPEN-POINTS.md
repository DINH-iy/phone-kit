# Fuck Google Restrictions: open points

The app was called Phone Kit before. The project folder and the code still have that name.

Last updated: 2 January 2027, 00:51

- [ ] = still to do
- [x] = done (done points go away at the next update)

## 1. Being worked on now

- [ ] **The list of all apps sometimes stops scrolling.** The cause is not found yet. The app on the Pixel keeps a read-out. When it happens: don't press Back or Home, connect the cable and say so.
- [ ] In a full-screen app, like a video, the first swipe down still shows Google's buttons for about 2 seconds. Android doesn't tell apps about that.

- [ ] **Ticket prices need renewing** on 1 June 2027 (NS) and 1 January 2028 (all). Until that is done the app shows them with a "~" by itself. How: tools/fares/make.cjs. The prices of the P+Rs themselves are in ParkRides.kt, each with its source.

## 2. Ready

On the Pixel since 2 January 2027, 00:51 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: a tap on a price on the map** always opens that option. Zoomed out, it opened the street behind it. Also in the app for the family (version 1.9).

On the Pixel since 2 January 2027, 00:38 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: a time slider on the map.** The button "Only prices" at the top switches it on. The arrows go a day back or ahead, and the map changes colour while you slide.
- [x] **Parking: a lighter map.** Only the part you look at is made, with a bit around it. From far away the shapes are simpler and the parking meters are left out.
- [x] **Parking in Dutch**, with your own translation. It follows the phone, or choose it at the car button, under "Language". The words are in app/src/main/assets/parking/nl.json, and `node tools/words/check.cjs` checks them.

All of this is also in the app for the family (version 1.8).

On the Pixel since 2 January 2027, 00:16 (tried on the test phone, not yet by hand on the Pixel):

- [x] **The arrows in the main menu** can be pressed too. Before, only the name next to it worked.

On the Pixel since 2 January 2027, 00:07 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: only prices.** Tap the clock button at the top, then "Only prices": choose one day and time, without saying when you leave. The map and the cards then show what an hour costs at that moment. Also in the app for the family (version 1.7).

On the Pixel since 1 January 2027, 23:58 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: the price chart** shows what an hour costs at each time, for one street that is named under it. Your stay is brighter.
- [x] **Parking: save a whole trip** with the bookmark next to "All options". Opening it again shows all options.
- [x] **Parking: copy the address** of an option and of the parking meter.
- [x] **Parking: a clearer hint** about tapping and holding the map.
- [x] **Parking: a zone code for every car with a parking meter nearby.** Streets with more than one code had none. "Zone on the meter" = the code of the nearest meter, so check it there. Q-Park and ParkBee have no link that opens a zone: the code is copied, and the app says so. Still to try for real in Q-Park.

All of this is also in the app for the family (version 1.6).

On the Pixel since 1 January 2027, 23:28 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: searching without internet** says so, instead of "Nothing with that name". Also in the app for the family (version 1.5).

On the Pixel since 1 January 2027, 23:24 (tried on the test phone, not yet by hand on the Pixel):

- [x] **The main menu shows everything**: the five apps at the top, then all parts in groups, each with a few words about what it does. New there: Parking, Device care, Widgets, Pages, App icons and Clear all.

On the Pixel since 1 January 2027, 23:13 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: P+R prices and offers of the towns themselves.** 99 P+Rs instead of 41. Amsterdam with the P+R card for groups, Rotterdam with how long it is free, one ticket for up to 5 people in Utrecht and Groningen, Eindhoven, The Hague (Victory Boogie Woogie), Den Bosch, and the whole price list of NS. Only where a town gives no price or an unclear one it stays a "~": Berlijnplein, Nesselande, Bergen op Zoom, Arnhem, Breda Prinsenbeek, Maastricht Noord, Mariahoeve, Spaarnwoude, Overveen. Also in the app for the family (version 1.4).

On the Pixel since 1 January 2027, 23:00 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: real ticket prices.** NS between all its stations, and GVB (Amsterdam) and RET (Rotterdam) from each P+R to every stop without changing, from the files the companies publish themselves. Everything that is not a real price for sure has a "~": trips where you change, P+Rs without a price for 2027, old garage prices, holidays. Also in the app for the family (version 1.3).

On the Pixel since 1 January 2027, 22:47 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: save a place.** The bookmark next to the price. What you saved is at the top when the app opens, the newest first. A tap goes to that place on the map, with the prices of now and Drive there. Also in the app for the family (version 1.2).
- [x] **Parking: where you want to be is white on the map**, with "Here". The places that were found keep the colour of their price, and say Best, Cheapest or Fastest.
- [x] **Parking: the progress is one small line on the map**, no longer over the list.
- [x] **Folders: the same colour panel as on the home screen**, with opacity, the values, recent colours, Cancel and Done.

On the Pixel since 1 January 2027, 22:30 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Folders: any colour you like.** The round button with all colours on the Folders page.

On the Pixel since 1 January 2027, 22:24 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Our widgets on every home screen**, also the one of the Pixel: Weather, Weather forecast, Rain, Calendar, Device care and Picture. They look the same and their buttons work. They renew when the screen goes on and about every quarter of an hour. How see-through or round they are can only be changed on our own home screen, and a picture can only be blurred there.
- [x] **Parking: how many people.** A button at the top. Tickets are counted for everyone, parking once. Also in the app for the family (version 1.1).
- [x] **Picture widget:** the corners don't jump any more when it opens.

On the Pixel since 1 January 2027, 21:54 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: leave at a day and time you choose**, up to a month ahead. Also when you are parked: tap the time.
- [x] **Parking: the way back.** The times show when to go back, and when you are at the car and home. Prices include the way back.
- [x] **Folders:** the line about the colour for all folders is always there.
- [x] **Parking as an app of its own, for the family.** Android 10 and newer, not for iPhone. It has no automatic updates: a new version has to be sent and installed again. Build it with `gradlew :parking:assembleRelease`, and make `versionCode` in parking-app/build.gradle.kts one higher each time.

On the Pixel since 1 January 2027, 21:33 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: favourite places.** The star next to the address. They are at the top of the panel and of the search. Tap the star again to give it a name or to remove it.
- [x] **Parking: Cheaper nearby** under the price of a place you tapped compares it with the rest. All options goes back to the list.
- [x] **Parking: the map stays where it is** when you remove the address. Only the location button goes back to where you are.
- [x] **Parking: no white marker** behind a price.

On the Pixel since 1 January 2027, 21:18 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Permissions** shows everything the app may do, which parts use it, and if it is on. A tap gives it or takes you to where you can take it away. Something new shows up there by itself.

On the Pixel since 1 January 2027, 21:08 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: move the car or leave it.** When it only costs money for a part of the time, the list also has "Move at 18:00", with where to go then. Each way says what it saves and how much longer it takes, there and back.
- [x] **Parking: Cheap, Balanced or Comfort.** Decides what the best pick is. The last button at the top.
- [x] **Parking: compare a place of your own**, with a guess for the bus or train from there.
- [x] **Parking: Walk route and Transit route** open Google Maps, from the car to where you are going.
- [x] **Folders: Use for all folders** gives the folders with their own colour the one of that page too. With Undo.
- [x] **Seconds in the clock** at the top left. It is on, with a switch in the app. The app got a permission for that over the cable (WRITE_SECURE_SETTINGS), which is lost when the app is uninstalled.

On the Pixel since 1 January 2027, 20:49 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Parking: see what it is doing.** While it looks, a small bar shows Prices, Drive and Walk, each with a tick when it is done.
- [x] **Parking: a calmer screen when you are parked.** Only until when, 30 minutes more, the way to the car, Pay, and I'm leaving. Everything about paying is behind Pay.
- [x] **Parking: slide back to earlier today** in the prices for the day.
- [x] **Parking: money, walking and public transport** can be set before you choose a place.

On the Pixel since 1 January 2027, 20:41 (tried on the test phone, not yet by hand on the Pixel):

- [x] **The home screen stays after an update.** Android showed Google's home screen then, until you pressed Home. Needs the switch Clear all, which is on.
- [x] **Parking: hold a place on the map** to see where to park if you go there.

On the Pixel since 1 January 2027, 20:29 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Clean now** in Device care. With the helper of Separate app sound running it closes apps in the background. Without it, it closes your recent apps with Clear all.
- [x] **Parking**, an app of its own in the list of apps.
  - A map of the Netherlands with what an hour costs in each zone, with the real prices, day tickets, free evenings and holidays.
  - Where are you going: the cheapest ways first. On the street, a free street outside the zones, a garage, or a P+R with public transport. With the walk, the drive, the fuel and the tickets.
  - Buttons above the list for all, street, garage or P+R, each with its cheapest price. The list, the map and the prices for the day then only show that kind. A "~" means the price is old, as with most garages.
  - A small price for an hour in each area on the map, for the time you chose.
  - Pull the panel down to only its bar, for a big map to look around. Tap a street and the panel comes back with the price.
  - Advice within your limits: how much money, walking and public transport at most. You get the best pick, the cheapest and the fastest, with the time you are there.
  - Prices for the day: a bar for each time you can arrive, and when it is the cheapest, for today and the next six days.
  - Search while you type: streets, towns, postcodes, garages, and places like a museum or a station.
  - It looks like an app of the Pixel itself: the colours of the wallpaper, Google's letters, and a panel to pull up. With as little text as possible.
  - Hold the bars and slide to see the price of each time. Let go to choose that time.
  - Your cars by number plate: what they use, and if they fit in a garage. Choose which one you take.
  - Park here: remembers where the car is and warns 10 minutes before the time is over.
  - The nearest parking meter for the zone you are in, with the way to it, and all known meters as a P on the map. There you pay with your bank card, without an account or a fee. The places are from the open data of the RDW. Utrecht gives about one point for each zone, so there it is less exact.
  - Paying is also possible in ParkBee or Q-Park, which say they ask no fee for parking on the street. The zone code is copied for you. Starting parking in the register (NPR) ourselves needs a contract with SHPV, a check by RDW and a certificate. The one open way we found is a text message to SMSParking, which costs €0.35 each time or €2.35 a month plus €0.16 (looked up 1 January 2027). MoveYou sells a ready-made connection (Park API) that can start and stop parking, for companies and for a fixed amount each month that is not on its site.

On the Pixel since 1 January 2027, 17:18 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Mixed weather**: rain and snow, rain and sun, snow and sun, freezing rain, thunder with hail, thunder with snow. With their own drawing and words.
- [x] **Moving weather drawings** in the widgets: rain and snow fall, lightning flashes. They move for 12 seconds each time you come to the page and then stand still, to save the battery.
- [x] **Weather is an app of its own** in the list of apps, with an icon.
- [x] **Two fingers towards each other** on the home screen open the page editor, like on the S22.

On the Pixel since 1 January 2027, 16:52 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Google Discover in the page editor**: a card before the first page with a switch, like on the S22.
- [x] **Dots**: two stripes for Google Discover and a little house for the main page.
- [x] **Device care** may now read the temperature of the CPU.

On the Pixel since 1 January 2027, 16:36 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Google Discover** left of the first page: swipe right there. Switch: Fuck Google Restrictions, Google Discover.
- [x] **Device care**, a widget with battery, memory, storage and temperature. Tap it for everything. It only measures while you look at it. Hold an empty place, Widgets, Fuck Google Restrictions, Device care.
- [x] **The calendar of the old phone** (293 events) is on the Pixel as "My calendar", and the 4 Outlook calendars have their old colours.

Finished on 1 January 2027, 16:10 (tried on the test phone):

- [x] **Colours of calendars**: the drop behind a calendar in the menu. Only this app uses it. Events with a colour of their own keep it.

Finished on 1 January 2027, 16:00 (tried on the test phone):

- [x] **Map of the world** for places outside the Netherlands and Belgium, in the same look. The rain is the radar of the past 2 hours, because there is no free one for the coming hours. Where no radar looks the map is dark. The wind is the forecast, for the area around the place.

Finished on 1 January 2027, 15:32 (tried on the test phone):

- [x] **Corners of a widget**: hold a calendar, weather or rain widget, Appearance, and move the sliders for the background and the corners.
- [x] **Reload button** in the top right corner of the weather widgets.
- [x] **The map is in the app**, so it opens faster. The rain you look at is fetched first. Every moment is one sharp picture.
- [x] **Rain in the graph is deep blue, snow is white.** Falling rain and snow are easier to see.
- [x] **Places all over the world** are also found by their Dutch name, like Parijs, with the biggest one first.
- [x] **The rain at the top keeps falling** on the Radar page.
- [x] **Softer arrows** on the wind map.
- [x] **Where the maps and the weather come from** is only at the bottom of the settings now.

Finished on 1 January 2027, 15:05, on the Pixel since 15:14 (tried on the test phone, not yet by hand on the Pixel):

- [x] **Rain in the look of the weather app**, without the Share button.
- [x] **Maps of rain, snow, clouds and wind.** The rain has the colours of the example: pale, dark and red, with the same limits as the graph. The wind has arrows with the speed and moving streaks. The map also loads faster.
- [x] **See-through widgets**: hold a calendar, weather or rain widget, Background, and move the slider.
- [x] **Google's buttons no longer appear** when the notifications open or close over the home screen.

New on 1 January 2027, 14:55:

- [x] **Rain**, an app of its own in the list of apps, like Buienalarm: a graph of the next 2 or 24 hours, and a map with moving rain that you can drag and zoom. Also opens from the weather: the rain card at the top and the map at the bottom. The map is only for the Netherlands, Belgium and a bit around them.
- [x] **Rain alerts**, behind the bell: up to 45 minutes before it starts. Android looks about every 15 minutes, for the place where the weather was last updated.
- [x] **Rain widget** with the graph. Hold an empty place, Widgets, Fuck Google Restrictions, Rain.
- [x] **Rain is blue in the weather drawings**, and snow has white snowflakes.
- [x] **The home screen no longer stays empty** after leaving it with a picture open.

On the Pixel since 1 January 2027, 3:02:

- [x] **Weather: swipe left and right** to the next or previous day, on the same screen. The Back button goes back to today. Over the card with the hours, your finger first scrolls through the hours.
- [x] **Weather: 26 funny people** with the real Wojak faces. Who you see depends on the season, the weather, the time and special days like New Year, King's Day, Halloween and Christmas.
- [x] **Weather: what it feels like, the chance of rain and the wind** are at the top of every day, where it was empty.
- [x] **Weather widget: dark see-through background**, so it is easier to read.
- [x] **Picture widget: always the whole picture.** Tap it to see it big, with Blur, Change and Remove under it, in the look of Google's own buttons. Double tap or two fingers zoom in. Tap next to it to close it. A blurred picture says "SPOILER" on the home screen.
- [x] **Names under the icons all have the same size.**
- [x] **Separate app sound: one switch**, "Start after a restart". No more steps and no code to type. You need your own Wi-Fi once to switch it on, and after a restart. Playing works without Wi-Fi.

On the Pixel since 1 January 2027, 1:45:

- [x] **New name**: Fuck Google Restrictions.
- [x] **New app icon**: white, with the purple and yellow squares.
- [x] **Names of apps and folders wrap** instead of being cut off: on the home screen, in all apps and in folders. Two lines, and a third when needed.

On the Pixel since 1 January 2027, 1:33:

- [x] **Separate app sound without the PC.** Set it up once: Fuck Google Restrictions, Separate app sound, and follow the 4 steps on that page. After that it starts by itself after every restart, as soon as the phone is on your own Wi-Fi. (Easier now, see above.)

On the Pixel since 31 December 2026, 23:51:

- [x] **New app icon**: purple, with a white phone and blocks on its screen.

On the Pixel since 31 December 2026, 23:36:

- [x] **No bin on the main page**, because that one can't be deleted.
- [x] **Separate app sound**, as on the S22: the apps you choose play on the Bluetooth speaker, everything else on the phone, at the same time. Or the other way around. Button "App sound" in the quick buttons of the side panel; you choose the apps on the Fuck Google Restrictions page, Separate app sound. It is off until you switch it on.

On the Pixel since 31 December 2026, 20:18:

- [x] **Moving a page**: hold it and keep it at the left or right side. It goes on, place after place, until you move it back or let go.
- [x] **A tap on a small page** always opens that page, also when you tap on a widget in it.
- [x] **The sun is always yellow**, in the weather, the widgets and the calendar. It no longer follows the colours of the phone. The moon is soft blue.
- [x] **The project folder is tidy**: the code is in a folder per part of the app, the documents are in `docs`.

On the Pixel since 31 December 2026, 20:02:

- [x] **Calendar in the style of the S22**, an app of its own: year, month, week, day, a list and search. You can add, change and delete events, also repeating ones. ☰, Add account shows step by step how your Google and Outlook calendars get in.
- [x] **Calendar widget** with the month, from 3x2 to 5x5. Hold an empty place, Widgets, Fuck Google Restrictions, Calendar.
- [x] **Weather: tap a day**, on the weather screen or in the big widget, to see its hours, rain, sun and moon.
- [x] **Weather widgets: a refresh button.**
- [x] **Weather: animations**, and the moon goes from sunset to sunrise when the sun is down.
- [x] **The same weather everywhere.** The widget could show rain for a day where the weather screen showed sun, because it took the worst of the whole day and night.
- [x] **Side panel: animations** when it opens, closes and changes, and when you press something.
- [x] **Page dots** move along with your finger.
- [x] **Icons from the S22**: camera, phone, My Files, Chrome and clock. Hold an app, Change icon, Galaxy.

On the Pixel since 31 December 2026, 18:47:

- [x] **Side panel: contacts.** Your own list of people. Tap somebody to call, send a message or open their contact page. The first time you tap the plus, Android asks if Fuck Google Restrictions may see your contacts and may call. They stay on the phone. People with a star in your contacts are in it to start with.
- [x] **Side panel: Clear all**, at the bottom of the quick buttons. It opens recent apps, clears them and goes to the home screen.
- [x] **Your own favourites** in the second row of all apps, 5 at most. Hold an app for "Add to favourites", or hold a favourite for "Choose favourites". Until you choose, the apps you use most are there.
- [x] **Picture widget** from 1x1 to 5x5, on the main page 3 rows at most. Hold an empty place, Widgets, Fuck Google Restrictions, Picture.
- [x] **The Themes button is gone** from the page editor. It opened the same page as Wallpaper.
- [x] **Display size**: after changing it, the lines and the side panel bar have the right size at once.
- [x] **Folder colours with very large text** fit on the screen.

On the Pixel since 31 December 2026, 17:00:

- [x] **Weather screen** in the style of the S22: tap the weather on the home screen. Hours, rain, 7 days, air, wind, sun, moon, rain radar, pollen, and other places in the menu. Without the videos.
- [x] **Side panel**: away in full screen, always on the same long side of the phone, and it only opens when you really pull it. A tap no longer opens it. Hold the bar for almost a second to move it.
- [x] **All apps**: two rows on top, first the apps you opened last, then your favourites.
- [x] **Searching on the home screen**: the background stays blurred.
- [x] **Clear all** fades in and out together with Google's own buttons.
- [x] **Open on connect: "Open in the background"**, a switch for Android Auto and for each Bluetooth device. The apps start without you seeing them.

## 3. To check on the real phone

- [ ] **Parking without a fee**: park once for a short time with ParkBee and look if you only pay the price of the street. An old page of Q-Park still mentions a fee of €0.31.
- [ ] **Parking**: is the zone the same as on the sign?
- [ ] **Parking**: is there really a meter where the app says so?
These were only tested on the test phone on the computer.

- [ ] **The calendar with your Google and Outlook accounts.** It was only tested with pretend calendars.
- [ ] **Reminders**: they come from Google Calendar or Outlook, as before. Fuck Google Restrictions can give them too, that switch is off. With both on, you get them twice.
- [ ] **Separate app sound after a restart**: switch on "Start after a restart" once, restart the phone, and see if it starts by itself.
- [ ] **Separate app sound with your own Bluetooth speaker.** This is the most important one: it was only tested with a pretend speaker, and a real Pixel can handle sound differently.
- [ ] **The new animations**: smooth, and not too slow or too much?
- [ ] **The weather screen**: is everything readable and smooth, and does it open quickly?
- [ ] **The side panel**: is the pull right now, or still too easy or too hard?
- [ ] **Swiping between pages in Firefox** with an add-on. Fuck Google Restrictions can't do this itself.
- [ ] **Contacts in the side panel** with your own contacts and photos, and a real call.
- [ ] **The picture widget** with your own photos.
- [ ] **The compass**: next to another compass, away from magnets and with the case off. Before, the Pixel measured a field of about 90 while it should be about 49 here, so there was a magnet or metal close by.
- [ ] **The torch levels and SOS** with the real light.
- [ ] **The new home screen** in daily use: widgets, folders, moving apps.
- [ ] **Clear all** next to Google's two buttons: does it look the same, and does it come and go with them?
- [ ] **A picture in WhatsApp** to full screen and back.
- [ ] **The camera from the lock screen.**
- [ ] **Open on connect** with a real car and a real Bluetooth device, also with "Open in the background" on.
- [ ] **Restarting the phone** with everything switched on.
- [ ] **Battery use** after a full day.
- [ ] **TalkBack** (the screen reader): only the texts were checked, not how it works in daily use.

## 4. Questions for you

- **Parking: exact public transport times.** Now the time and price of public transport are an estimate, and "See the trip" opens Google Maps. A free planner (Transitous) can give the exact trip inside the app, but only for apps whose code is public, and it wants a contact address. Do you want that?

## 5. Put aside

- [ ] **Parking: Google's times.** Driving times with traffic, and real public transport times for P+R. Put aside on 1 January 2027, because the page to set up the account was blocked by Cloudflare. Nothing is built yet. Parking works without it, with times without traffic and an estimate for public transport. To go on:
  1. Set up [Google Maps Platform](https://developers.google.com/maps/get-started) with **Pay as you go**, not a subscription, and with a Dutch address.
  2. Turn on only **Routes API**.
  3. Lock the key to Android app `nl.phonekit`, SHA-1 `49:9D:56:9D:7B:2A:BE:73:7E:80:31:3A:8F:E1:EA:E9:C2:54:52:A9`, and to Routes API.
  4. Set the quota of Routes API to **150 requests a day**. That stays below the 5,000 free requests a month with traffic (looked up 1 January 2027).
  5. Put the key in `local.properties` as `googleRoutesKey=...`. That file doesn't go to GitHub.

## 6. What Android doesn't allow

These can't be solved, only made less visible.

- **Google Discover that slides along with your finger.** Since December 2026 the Google app refuses this for every home screen that isn't Google's or the maker's own. So the swipe opens the Google app. It could work with an older Google app, but you chose to leave the Google app as it is, so our helper app is gone from the Pixel again.
- **Separate app sound right after a restart without Wi-Fi.** It can only start on a Wi-Fi network where you allowed Wireless debugging. Once it runs, it goes on without Wi-Fi too. It stops when USB debugging goes off.
- **Two ordinary Bluetooth speakers at the same time.** Only with newer LE Audio devices, and then both play the same.
- **Swiping to the next page in Firefox.** Android lets an app go back in another app, but not forward. An add-on inside Firefox can do both.
- **Opening an app in the background** isn't always completely unseen. An app with its own loading screen can show for a moment, and then Fuck Google Restrictions puts you back where you were.
- **Faint spots where Google's buttons are.** An app may not remove those buttons, only cover them.
- **Swiping down from the top in a full screen app** shows Google's own buttons for about 2 seconds.
- **Recent apps with the phone sideways** show Google's buttons as long as Google's home screen is the home app. With Fuck Google Restrictions as the home app they stay hidden.
- **Folders on Google's home screen** can't be changed by another app. That is why Fuck Google Restrictions has its own home screen.
- **Weather straight from KNMI** isn't practical: they give large files for the whole country. Fuck Google Restrictions does use KNMI's forecast, but gets it through Open-Meteo.com.
- **Tasks and Reminders of the S22 calendar.** Android has no shared place for those, only for events.
- **Clear all** needs its own permission, because it has to read the recent apps screen. It ignores every other screen, and it is off until you switch it on.

- **Recent apps right after a change between dark and light** can stay empty once, with Fuck Google Restrictions as the home app. That is Google's own recent apps screen, it also happens with all other parts of Fuck Google Restrictions switched off. Open it again and it is fine.
