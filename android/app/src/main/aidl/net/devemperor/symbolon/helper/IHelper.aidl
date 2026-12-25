package net.devemperor.symbolon.helper;

import android.os.ParcelFileDescriptor;
import android.view.InputEvent;
import android.view.Surface;
import net.devemperor.symbolon.helper.IHelperClient;

/** What the helper does for the app. It answers nobody else. */
interface IHelper {
    int version();
    /** Starts the helper of this app file and ends this one. */
    void renew(String apk);
    void stop();
    void watch(IHelperClient client);

    /** A display that is drawn on this surface. Its number, or -1. */
    int open(in Surface surface, int width, int height, int density, String name);
    /** Without a surface, the display is off, and the app rests as behind a dark screen. */
    void resize(int display, int width, int height, int density, in @nullable Surface surface);
    /** The app that runs there ends with it. */
    void close(int display);
    /** Opens an app on this display, wherever it has been before. */
    boolean start(int display, String component, int user);
    /** How many apps are open there, or -1 if Android does not say it. */
    int count(int display);
    oneway void input(int display, in InputEvent event);

    /** "wifi", "bluetooth" or "hotspot" */
    boolean set(String what, boolean on);
    /** The text on the clipboard. */
    String clip();
    /** Whether Android lets this app show the screen without asking each time. It stays like that after the helper has gone. */
    void screenAtOnce(boolean on);

    // new ones only at the end: a helper of an older version is still asked for its version, and to begin anew

    /** What this phone knows of "dark" and "sound", with spaces between. */
    String able();
    /** The screen goes dark, but the phone stays awake, and the PC still sees everything. */
    boolean dark(boolean on);
    /**
     * Everything the phone plays, with 48 kHz, 16 bit and two channels. The phone itself is silent until nobody reads from this
     * pipe any more.
     */
    @nullable ParcelFileDescriptor sound();
    /**
     * What the phone offers on every cable as soon as it is unlocked, as Android counts it: 0 is nothing but charging, -1 is not
     * known. Whenever that changes, Android begins USB debugging anew, and everything ends that was started with it.
     */
    long usbDefault();
    /** This may be the end of the helper. */
    void setUsbDefault(long functions);
    /** Lets this app change the settings of Android that need a PC, such as wireless debugging. It stays like that. */
    boolean allowSettings();
}
