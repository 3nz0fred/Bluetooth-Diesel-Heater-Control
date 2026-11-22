package com.dieselheater.core.controller

/** Android wording for connection problems (the Windows texts named Windows Settings and the phone app). */
object Messages {
    const val BT_OFF = "Bluetooth is turned off. Turn it on, then try again."
    const val NOT_FOUND = "{name} wasn't found. Make sure the heater has power and is within a few metres, " +
        "then search again."
    const val CANT_REACH = "Can't reach the heater — out of range, or the PC app / Sunster app is connected to it."
    const val SCAN_FAILED = "Bluetooth scan failed ({error}). Check that Bluetooth is turned on."

    fun notFound(name: String): String = NOT_FOUND.replace("{name}", name)

    fun scanFailed(error: String): String = SCAN_FAILED.replace("{error}", error)

    /** Python `connect_error_text`: the most likely real cause, from the transport's kind (not its text). */
    fun connectErrorText(e: Throwable, name: String): String = when ((e as? TransportException)?.kind) {
        TransportException.Kind.BLUETOOTH_OFF -> BT_OFF
        TransportException.Kind.NOT_FOUND -> notFound(name)
        else -> CANT_REACH
    }

    /** The hint after [RECONNECT_HINT_AFTER] failed reconnects: Bluetooth off if that's the cause, else CANT_REACH. */
    fun reconnectHint(e: Throwable, name: String): String =
        if (connectErrorText(e, name) == BT_OFF) BT_OFF else CANT_REACH
}
