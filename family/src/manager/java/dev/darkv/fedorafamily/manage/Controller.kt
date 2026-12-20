package dev.darkv.fedorafamily.manage

import android.net.Uri
import dev.darkv.fedorafamily.hub.TalkWay
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.Conn
import kotlinx.coroutines.flow.StateFlow

/** What the management screens need. The admin app changes the family directly, the parent app asks the hub to. */
interface Controller {
    /** Null until the family is known. */
    val family: StateFlow<Family?>
    val admin: Boolean
    /** One line about the connection, shown under the title. */
    val link: StateFlow<String>
    /** A short message about something that just happened or is going on, or "". */
    val note: StateFlow<String>
    /** App icons from the kids' devices: base64 PNGs by package. */
    val icons: StateFlow<Map<String, String>>
    fun send(m: Mutation)
    /** Sends the APK the user picked to a kid's device and installs it there. */
    fun installApk(kid: String, uri: Uri, label: String)
    /** The connection to the home hub, which shows how pairing one goes. */
    val homeConn: StateFlow<Conn>
    /** Pairs the home hub at [address] that shows [code]. Admin only. */
    fun pairHome(address: String, code: String)
    /** The newest Family Kids on GitHub, as the hubs last found it. */
    val kidsRelease: StateFlow<AppRelease?>
    /** How this phone hears about kids' requests away from home, when there is something to say; "" otherwise. */
    val pushNote: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow("")

    /** Whether talking reaches kid [kid]'s device now, and if not, why not. */
    fun talkWay(kid: String): TalkWay = TalkWay.OFFLINE
    /** The talk button for [kid] is held: false when the microphone can't be used. */
    fun talk(kid: String): Boolean = false
    /** The talk button was let go. */
    fun endTalk() {}
    /** The kid the parent is talking to now, or "". */
    val talkingTo: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow("")
    /** The kid whose answer plays now, or "". */
    val hearing: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow("")
}
