package net.devemperor.symbolon.helper;

/** What the app hears from the helper. */
oneway interface IHelperClient {
    /** Something was copied somewhere on the phone. */
    void copied(String text, boolean secret);
}
