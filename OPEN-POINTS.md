# Phone Kit: open points

Last updated: 31 December 2026, 19:00

- [ ] = still to do
- [x] = done (done points go away at the next update)

## 1. Being worked on now

- [ ] **Weather: tap a day** to see its hours, rain, wind, sun and moon.
- [ ] **Weather widget: a refresh button.**
- [ ] **Weather: animations**, and the moon on the sunrise and sunset bar when the sun is down.
- [ ] **Side panel: nicer animations.**
- [ ] **Home screen: the page dots** move along while you swipe.
- [ ] **App icons from the S22**: camera, phone, My Files, Chrome and clock.
- [ ] **Calendar like on the S22**: a screen with month, week, day and list, the month widget, and Google and Outlook calendars.

## 2. Ready

On the Pixel since 31 December 2026, 18:47:

- [x] **Side panel: contacts.** Your own list of people. Tap somebody to call, send a message or open their contact page. The first time you tap the plus, Android asks if Phone Kit may see your contacts and may call. They stay on the phone. People with a star in your contacts are in it to start with.
- [x] **Side panel: Clear all**, at the bottom of the quick buttons. It opens recent apps, clears them and goes to the home screen.
- [x] **Your own favourites** in the second row of all apps, 5 at most. Hold an app for "Add to favourites", or hold a favourite for "Choose favourites". Until you choose, the apps you use most are there.
- [x] **Picture widget** from 1x1 to 5x5, on the main page 3 rows at most. Hold an empty place, Widgets, Phone Kit, Picture.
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

On the Pixel since 29 December 2026, 20:00:

- [x] **Swipe left or right over the side panel** to go to the next tool or panel, in the order of the menu, and round again at the end. Closing: tap or swipe next to the panel, or Back.
- [x] **Compass in the style of the S22**, with true north, a warning when a magnet or metal is close, a Calibrate button, and your place with latitude and longitude that you copy with a tap. The exact place is only asked for when you press "Show exact place". The country isn't shown, because the list of places in the app has no countries.
- [x] **Torch with 5 brightness levels** and rings of dots, and an **SOS button** that pulses through them.
- [x] **Open on connect with several apps.** All tests on the test phone went well.

## 3. To check on the real phone

These were only tested on the test phone on the computer.

- [ ] **The weather screen**: is everything readable and smooth, and does it open quickly?
- [ ] **The side panel**: is the pull right now, or still too easy or too hard?
- [ ] **Swiping between pages in Firefox** with an add-on. Phone Kit can't do this itself.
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

Nothing at the moment.

## 5. What Android doesn't allow

These can't be solved, only made less visible.

- **Swiping to the next page in Firefox.** Android lets an app go back in another app, but not forward. An add-on inside Firefox can do both.
- **Opening an app in the background** isn't always completely unseen. An app with its own loading screen can show for a moment, and then Phone Kit puts you back where you were.
- **Faint spots where Google's buttons are.** An app may not remove those buttons, only cover them.
- **Swiping down from the top in a full screen app** shows Google's own buttons for about 2 seconds.
- **Recent apps with the phone sideways** show Google's buttons as long as Google's home screen is the home app. With Phone Kit as the home app they stay hidden.
- **Folders on Google's home screen** can't be changed by another app. That is why Phone Kit has its own home screen.
- **Weather straight from KNMI** isn't practical: they give large files for the whole country. Phone Kit does use KNMI's forecast, but gets it through Open-Meteo.com.
- **Clear all** needs its own permission, because it has to read the recent apps screen. It ignores every other screen, and it is off until you switch it on.

- **Recent apps right after a change between dark and light** can stay empty once, with Phone Kit as the home app. That is Google's own recent apps screen, it also happens with all other parts of Phone Kit switched off. Open it again and it is fine.
