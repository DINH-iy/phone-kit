# Phone Kit: open points

Last updated: 29 December 2026, 19:45

- [ ] = still to do
- [x] = done (done points go away at the next update)

## 1. Being worked on now

- [ ] **Open on connect: more than one app per connection.** An app that is already open is left alone, also when it is set for both Bluetooth and Android Auto.
  It is on the Pixel, the last tests on the test phone are still running.

On the Pixel since 29 December 2026, 19:40:

- [x] **Search bar and weather are widgets now.** Hold them to move, resize or remove them. The weather page on the left can go too. You get them back with Widgets > Phone Kit.
- [x] **Apps button** next to Widgets: tick the apps you want on that page.
- [x] **Original icons** everywhere. Hold an app > Change icon to choose something else for that app.
- [x] **No text any more about where the weather comes from.** It is still in the licences file of the project.
- [x] **Clear all** has exactly the colour, see-through level and letters of Google's two buttons.
- [x] **A short vibration when you swipe the side panel.** With a switch: Phone Kit > Edge Panel > Vibration.
- [x] **Google's buttons no longer flash when a picture goes full screen** (WhatsApp).
- [x] **The lines are also there in the camera from the lock screen, during a call on the lock screen and on the PIN screen.** There you saw Google's buttons before.
- [x] **Google's buttons no longer stay after unlocking**, when you had locked the phone within 3 seconds after opening Android's Settings.

## 2. To build later

### Compass
- [ ] **It can point the wrong way without saying so.**
  Found on the Pixel: the magnet sensor measured a field of about 90, while the earth's own field here is about 49. So a magnet or metal was close by (a case, a stand, a charger), or the sensor has to be calibrated again. The app calculates correctly, but with a wrong measurement.
  - Show a clear warning when the field is too strong or too weak.
  - Check it again next to another compass, away from magnets, with the case off.
- [ ] **New look, in the style of the S22** (your choice). A big dial with small lines and numbers for the degrees, N, E, S and W on it, and it runs off the sides of the panel. In the middle a ring in the theme colour with a pointer at the top, and in it the direction and the degrees, such as "NE 40°". Below it the place, latitude and longitude, and at the bottom the Calibrate button.
- [ ] **Calibrate button.** Android has no command to calibrate the sensor. Moving the phone in a figure 8 does it. So the button shows that movement and tells you when the measurement is good again.
- [ ] **Show the place, latitude and longitude, and copy them with a tap.**
  Needs permission for your exact location. The app now only knows roughly where you are, for the weather. It will only ask when you use this.
- [ ] **True north.** The compass shows magnetic north, which is a few degrees off here. With the location this can be corrected.

### Torch
- [ ] **Brightness levels, in the style of the S22.** A big round button with rings of dots around it: the more rings are coloured, the brighter the light. Plus and minus below it.
  First check how many levels the light of the Pixel has. Without levels, plus and minus stay hidden.
- [ ] **SOS button** at the bottom: the light blinks SOS (three short, three long, three short) and the rings of dots pulse along. It stops with another tap and when the panel closes.

### Home screen
- [ ] **Picture widget** from 1x1 to 5x5 that shows one still picture (from the first plan).
- [ ] **"Wallpaper" and "Themes" open the same page of Google.** Give Themes its own use, or take it away.

## 3. To check on the real phone

These were only tested on the test phone on the computer.

- [ ] **The new home screen** in daily use: widgets, folders, moving apps.
- [ ] **Clear all** next to Google's two buttons: is it really the same now?
- [ ] **A picture in WhatsApp** to full screen and back.
- [ ] **The camera from the lock screen.**
- [ ] **Open on connect** with a real car and a real Bluetooth device.
- [ ] **Restarting the phone** with everything switched on.
- [ ] **Battery use** after a full day.
- [ ] **TalkBack** (the screen reader): only the texts were checked, not how it works in daily use.

## 4. Questions for you

- [ ] Do you also want a Clear all button in the side panel, next to the one in recent apps?

## 5. What Android doesn't allow

These can't be solved, only made less visible.

- **Faint spots where Google's buttons are.** An app may not remove those buttons, only cover them.
- **Swiping down from the top in a full screen app** shows Google's own buttons for about 2 seconds.
- **Recent apps with the phone sideways** show Google's buttons as long as Google's home screen is the home app. With Phone Kit as the home app they stay hidden.
- **Folders on Google's home screen** can't be changed by another app. That is why Phone Kit has its own home screen.
- **Weather straight from KNMI** isn't practical: they give large files for the whole country. Phone Kit does use KNMI's forecast, but gets it through Open-Meteo.com.
- **Clear all** needs its own permission, because it has to read the recent apps screen. It ignores every other screen, and it is off until you switch it on.

- **Recent apps right after a change between dark and light** can stay empty once, with Phone Kit as the home app. That is Google's own recent apps screen, it also happens with all other parts of Phone Kit switched off. Open it again and it is fine.

## 6. Cleaning up

- [ ] Remove the old branches and working copies when everything is in one version.
