package com.woody.trucktools;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * One plain page after an update: what changed and where to find it. Shown once per version on
 * the home screen (or the Bubbie Truck screen), and again any time from Updates and remote.
 */
final class WhatsNew {
    private WhatsNew() {}

    private static final String TEXT =
            "New in 0.18.0\n"
            + "\u2022 For the screen flashing hunt: a new button at the bottom of the home screen, \"It's flashing\". Tap it once when the flashing starts and once when it stops. Bubbie Truck then sends Claude the voltage, temperature, speed and time since start around that moment. It only reads; it changes nothing on the unit.\n"
            + "\u2022 Fix: after unplugging the iPhone, the CarPlay tile could keep saying connected for minutes.\n"
            + "\u2022 Claude can switch this version to behave exactly like 0.16.0 for one comparison drive.\n\n"
            + "New in 0.17.0\n"
            + "\u2022 Steering wheel buttons answer faster (about a tenth of a second sooner) and a shaky reading in the middle of a hold no longer counts as a second press. Holding a volume button steps a little more gently.\n"
            + "\u2022 Reports now list each wheel button press our reader saw and how busy the unit is, so Claude can see lag without you testing.\n\n"
            + "New in 0.16.1\n"
            + "\u2022 Fix: right after an update, Bubbie Truck could wrongly think CarPlay was down and reconnect it (about 13 seconds without CarPlay, seen on 21 Dec). It now asks the unit's own CarPlay flag first.\n\n"
            + "New in 0.16.0\n"
            + "\u2022 Microphone (in Settings): shows which microphone the unit listens to and lets you switch the external microphone and the sensitivity, one tap each. For callers who cannot hear you. Not yet tried on the truck.\n"
            + "\u2022 The home screen shows how long a Remote session has left, and the unit reports why a session ended.\n"
            + "\u2022 Your first three top swipes send Claude a list of what is on screen, to find the seller's gray panel. Nothing to do.\n\n"
            + "New in 0.15.0, from the morning in the truck\n"
            + "\u2022 Four sound buttons on the home screen under the speed: Rap, EDM, Country / Folk and Podcast. Podcast is lip sync mode (voice in step with the picture, no equalizer). The one in use is lit.\n"
            + "\u2022 Steering wheel with the headlights on: our own button reader, switched on for you. It reads the wheel itself and presses Volume, Next and Previous, lights on or off. Nothing to set up. If it ever misbehaves: Settings, Steering wheel buttons, switch it off, and the unit's own learned buttons (lights off only) are back.\n"
            + "\u2022 Learn the four buttons (same menu): files Next and Previous in the right place. Do not use the seller's learning screen for Next and Previous.\n"
            + "\u2022 Back on CarPlay now uses the method that passed on the truck: Back goes Home, CarPlay stays connected, the picture returns in about a second. It arms 6 seconds after CarPlay comes on screen.\n"
            + "\u2022 Talk to text and Siri no longer pull you into CarPlay from another screen. Tap the CarPlay tile to go there. Not yet tried on the truck. Off switch: Settings, CarPlay helpers.\n"
            + "\u2022 Equalizer: shorter pause on a preset change, three new presets, and the sliders are labelled as your own trim on top of the preset.\n"
            + "\u2022 Wheel wiring check is also on the Bubbie Truck screen.\n\n"
            + "New in 0.14.0\n"
            + "\u2022 Wheel wiring check (Settings, Steering wheel buttons): the six raw button inputs live, with the lights state and a plain verdict. For the day the dash is open.\n"
            + "\u2022 The unit checks in once when the truck is switched off, so a parked truck reports over Wi-Fi without waiting for the next start.\n\n"
            + "New in 0.13.0, from the evening in the truck\n"
            + "\u2022 Lip sync switch: one tap on the home screen (LS tile) and in the top swipe panel. Lip sync mode brings sound and picture closer together but has no equalizer. Tap again for the equalizer.\n"
            + "\u2022 The Radio tile opens the seller's radio again. Ours did not drive the tuner; it is being fixed and waits in Settings.\n"
            + "\u2022 Back on CarPlay: see 0.15.0 above. The Clear all button on the recent apps screen still ends CarPlay.\n"
            + "\u2022 Top swipe: an easier pull, and the seller's gray panel no longer comes down with ours.\n"
            + "\u2022 Changing an equalizer preset mutes the sound for half a second to hide the scratch.\n\n"
            + "CarPlay\n"
            + "\u2022 Back on the CarPlay screen can go Home, so CarPlay stays connected (switch in Settings, CarPlay helpers).\n"
            + "\u2022 If the iPhone is plugged in and CarPlay has not started after 45 seconds, it is restarted for you. The unit itself is never restarted without asking.\n"
            + "\u2022 A plain connecting screen with Retry and Skip, and a warning when a USB stick is on the port.\n\n"
            + "Home screen\n"
            + "\u2022 Hold a tile to move or remove it. Tap Edit tiles to add apps and quick buttons, up to 9.\n"
            + "\u2022 Swipe down from the very top edge of any screen for the Bubbie Truck controls.\n\n"
            + "Radio\n"
            + "\u2022 Our own radio screen (Settings) has a big frequency, Seek, six saved stations per band and a switch to US stations. It is not finished: the Radio tile uses the seller's radio.\n\n"
            + "Settings\n"
            + "\u2022 Settings now opens our own page: Wi-Fi, Bluetooth, sound, time zone, steering, CarPlay helpers, About. All seller settings is the last row.\n"
            + "\u2022 Seller extras (on the Bubbie Truck screen): switch off the seller's app store and unused skins, one at a time, with a Turn back on button.\n"
            + "\u2022 An engine reader is ready for a Bluetooth OBD2 adapter. It does nothing until one is paired.\n"
            + "\u2022 Files (in Settings): browse the unit and a USB stick, open media, install an app file. Truck status (in Settings): memory, storage, Wi-Fi, CarPlay and versions on one page.\n"
            + "\u2022 The CarPlay tile on the home screen now says Connected, Connecting, or what is missing.\n\n"
            + "Remote help\n"
            + "\u2022 Updates and remote has a Remote session button: the unit checks in every 20 seconds so Claude can read files, run checks and make changes while you sit in the truck. A message on screen tells you when Claude is done.\n\n"
            + "Sound\n"
            + "\u2022 Equalizer (bottom row): presets, Bass, Mid, Treble, and Reset to the truck's own sound.\n"
            + "\u2022 A lip-sync test switch at the bottom of the Equalizer screen.\n\n"
            + "On the Bubbie Truck screen\n"
            + "\u2022 Set the clock to Pacific time.\n"
            + "\u2022 Boot picture with Cooper. The original is saved first.\n"
            + "\u2022 An off switch for each new piece: Back on CarPlay, top swipe, automatic CarPlay fixing.\n\n"
            + "Every button now shows that it was pressed, and long jobs say Working, Done or Failed.";

    /** Shows the page if this version has not shown it yet. Never throws. */
    static void maybeShow(Activity a) {
        try {
            SharedPreferences p = a.getSharedPreferences("whatsnew", Activity.MODE_PRIVATE);
            int code = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
            if (p.getInt("seen", 0) >= code) return;
            p.edit().putInt("seen", code).apply();
            show(a);
        } catch (Throwable ignored) {
        }
    }

    static void show(Activity a) {
        try {
            TextView t = Ui.text(a, TEXT, 18, Ui.TEXT, false);
            int pad = Ui.dp(a, 24);
            t.setPadding(pad, Ui.dp(a, 8), pad, 0);
            t.setLineSpacing(Ui.dp(a, 3), 1f);
            ScrollView s = new ScrollView(a);
            s.addView(t);
            new AlertDialog.Builder(a)
                    .setTitle("What is new in Bubbie Truck " + BuildInfo.version(a))
                    .setView(s)
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }
}
