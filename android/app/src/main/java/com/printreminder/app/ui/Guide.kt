package com.printreminder.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.printreminder.app.Vm

private class Product(val name: String, val about: String, val link: String)

/**
 * Only printers that match what the app sends: ESC/POS over Ethernet, 80 mm paper, 203 dpi (576 dots across), automatic cutter.
 * Anything narrower than 576 dots would garble tickets, so check that before adding one.
 */
private val PRINTERS = listOf(
    Product("Rongta RP850", "The creator of this app uses this printer, and it works for them.", "https://www.amazon.com/dp/B019W8K2T4"),
    Product("Rongta RP850P", "A close relative of the RP850.", "https://www.amazon.com/dp/B0CJ8YF9MR"),
    Product("Rongta RP332", "Same connections, slightly slower.", "https://www.amazon.com/dp/B096RCQJ6P"),
    Product("Epson TM-T20III, Ethernet model", "A well-known brand. Pick the Ethernet model; the USB and serial one won't work.", "https://www.amazon.com/s?k=Epson+TM-T20III+Ethernet+C31CH51A9972"),
)

private val PAPER = listOf(
    Product("Phenol-free rolls, 10 pack", "3 1/8\" x 230', BPA and BPS free.", "https://www.amazon.com/dp/B0FQRJNKBK"),
    Product("Phenol-free rolls, 50 pack", "The same size, for heavy use.", "https://www.amazon.com/dp/B0D4WJDL69"),
)

@Composable
fun GuideContent(vm: Vm) {
    val c = LocalContext.current
    @Composable
    fun product(p: Product) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(p.name, style = MaterialTheme.typography.titleSmall)
        Text(p.about)
        SideButton("View on Amazon") {
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.link))) }.onFailure { vm.message = "No browser found to open the link." }
        }
    }

    Text("You need a receipt printer that connects to your home network.")
    Text("Printers", style = MaterialTheme.typography.titleMedium)
    PRINTERS.forEach { product(it) }
    Label("The others match by their listed specifications but haven't been tested with this app.")
    Label("Choosing another? Look for 80 mm paper, 203 dpi, ESC/POS and an Ethernet port. USB-only and Bluetooth-only printers won't work.")

    Text("Paper", style = MaterialTheme.typography.titleMedium)
    Text("A lot of receipt paper is coated with BPA or BPS. These can pass into your skin and may disrupt hormones. \"BPA free\" paper often still has BPS, so look for \"phenol free\".")
    PAPER.forEach { product(it) }

    Text("Set it up", style = MaterialTheme.typography.titleMedium)
    listOf(
        "Load the paper, then plug in the power.",
        "Run a network cable from the printer to your router. No free port? A small network switch adds more.",
        "Print its address: switch it off, hold FEED, switch it on, and let go when it prints. This is how Rongta printers do it; others may differ.",
        "The address must start with the same numbers as your Wi-Fi, such as 192.168.0. If it doesn't, connect the printer to a PC by USB and turn on DHCP with the maker's setup tool.",
        "On the same Wi-Fi, open the Printer tab, search, pick the printer and print a test ticket.",
    ).forEachIndexed { i, s -> Text("${i + 1}. $s") }
    SideButton("Open the Printer tab") { vm.screen = com.printreminder.app.Screen.PRINTER }
}
