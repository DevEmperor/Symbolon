package net.devemperor.symbolon.helper;

import android.os.ParcelFileDescriptor;

/** What the app hears from the helper. */
oneway interface IHelperClient {
    /** Something was copied somewhere on the phone. */
    void copied(String text, boolean secret);
    /** A picture was. It comes out of this pipe. */
    void copiedImage(in ParcelFileDescriptor image);
}
