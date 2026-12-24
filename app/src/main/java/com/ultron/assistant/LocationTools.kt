package com.ultron.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Location tools for Ultron (voice + the Home "Live Location" sheet):
 *  - send_live_location / stop_live_location: WhatsApp, WhatsApp Business, Messenger (via Accessibility, like a person tapping)
 *  - send_location_message: current location as a Google Maps link text (WhatsApp / Business)
 *  - navigate_to: live Google Maps navigation from where the user is (Delhi, Kerala, Gujarat, saved places ...)
 *  - get_my_location, distance_to, nearby_search, save_place, set_emergency_contact, send_emergency_location
 *
 * It never fakes/spoofs GPS. Sending a location to another person always asks fingerprint/PIN first.
 * Runs on a worker thread (UltronLiveClient or the sheet's own thread), never on the UI thread.
 */
class LocationTools(private val context: Context, private val ex: ActionExecutor) {

    private val app: Context = context.applicationContext
    private fun ok(m: String) = ActionResult(true, m)
    private fun fail(m: String) = ActionResult(false, m)

    fun execute(name: String, args: JSONObject): ActionResult = when (name) {
        "navigate_to" -> navigate(args.optString("place"), args.optString("mode"), args.optBoolean("avoid_tolls", false))
        "get_my_location" -> myLocation()
        "distance_to" -> distanceTo(args.optString("place"))
        "nearby_search" -> nearby(args.optString("category"))
        "save_place" -> savePlace(args.optString("name"), args.optString("address"))
        "set_emergency_contact" -> setEmergency(args.optString("contact_names"))
        "send_location_message" -> AuthGateRun("Location bhejna") {
            sendLocationMessage(args.optString("app"), args.optString("contact_name"), args.optString("message"))
        }
        "send_live_location" -> AuthGateRun("Live location bhejna") {
            sendLiveLocation(args.optString("app"), args.optString("contact_name"), args.optInt("duration_minutes", 60))
        }
        "stop_live_location" -> stopLiveLocation(args.optString("app"), args.optString("contact_name"))
        "send_emergency_location" -> AuthGateRun("Emergency location bhejna") { sendEmergency() }
        else -> fail("Unknown location action: $name")
    }

    private fun AuthGateRun(reason: String, block: () -> ActionResult): ActionResult =
        if (AuthGate.require(app, reason)) block()
        else fail("Fingerprint/PIN verify nahi hua, isliye '$reason' NAHI kiya. User ko batao.")

    // ------------------------------------------------------------------ position

    private fun hasPermission(): Boolean =
        app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermission(): ActionResult? {
        if (hasPermission()) return null
        (context as? Activity)?.let { act ->
            act.runOnUiThread {
                try {
                    act.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 94)
                } catch (_: Exception) { }
            }
        }
        return fail("Location permission chahiye. Maine permission popup dikha diya hai; user Allow kare aur command dobara bole.")
    }

    /** Fresh fix if possible (waits up to [timeoutMs]); otherwise the newest known position (max 15 min old). */
    @SuppressLint("MissingPermission")
    private fun currentLocation(timeoutMs: Long = 9000): Location? {
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val enabled = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try { lm.isProviderEnabled(it) } catch (_: Exception) { false }
        }
        var best: Location? = null
        for (p in enabled + LocationManager.PASSIVE_PROVIDER) {
            try { lm.getLastKnownLocation(p)?.let { if (best == null || it.time > best!!.time) best = it } } catch (_: Exception) { }
        }
        val now = System.currentTimeMillis()
        if (best != null && now - best!!.time < 45_000) return best
        if (enabled.isNotEmpty()) {
            val latch = CountDownLatch(1)
            var fresh: Location? = null
            val listener = object : LocationListener {
                override fun onLocationChanged(l: Location) { fresh = l; latch.countDown() }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
                @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            try {
                enabled.forEach { lm.requestLocationUpdates(it, 0L, 0f, listener, Looper.getMainLooper()) }
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
            } finally {
                try { lm.removeUpdates(listener) } catch (_: Exception) { }
            }
            fresh?.let { return it }
        }
        return best?.takeIf { now - it.time < 15 * 60_000 }
    }

    private fun address(l: Location): String? = try {
        if (!Geocoder.isPresent()) null
        else {
            @Suppress("DEPRECATION")
            Geocoder(app, Locale.getDefault()).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()?.let { a ->
                (0..a.maxAddressLineIndex).mapNotNull { a.getAddressLine(it) }.joinToString(", ").ifBlank { null }
            }
        }
    } catch (_: Exception) { null }

    private fun link(l: Location) = "https://maps.google.com/?q=${"%.6f".format(Locale.US, l.latitude)},${"%.6f".format(Locale.US, l.longitude)}"

    private fun locationText(l: Location, intro: String): String {
        val a = address(l)
        return buildString {
            if (intro.isNotBlank()) append(intro.trim()).append('\n')
            append("📍 ")
            if (a != null) append(a).append('\n')
            append(link(l))
        }
    }

    // ------------------------------------------------------------------ simple tools

    private fun myLocation(): ActionResult {
        ensurePermission()?.let { return it }
        val l = currentLocation() ?: return fail("Location nahi mili. Phone ka Location (GPS) ON karke dobara try karo.")
        val a = address(l)
        return ok("Abhi user yahan hai: ${a ?: "address nahi mila"} (lat ${"%.5f".format(Locale.US, l.latitude)}, lng ${"%.5f".format(Locale.US, l.longitude)}), accuracy ~${l.accuracy.toInt()} m. Maps link: ${link(l)}")
    }

    private fun placesPrefs() = app.getSharedPreferences("ultron_places", Context.MODE_PRIVATE)

    private fun savePlace(nameRaw: String, addressRaw: String): ActionResult {
        val name = nameRaw.trim().lowercase()
        if (name.isEmpty()) return fail("Place ka naam chahiye (jaise home, office)")
        val value = if (addressRaw.isNotBlank()) addressRaw.trim() else {
            ensurePermission()?.let { return it }
            val l = currentLocation() ?: return fail("Abhi ki location nahi mili, GPS ON karo.")
            "${l.latitude},${l.longitude}"
        }
        placesPrefs().edit().putString(name, value).apply()
        return ok("'$name' save ho gaya. Ab bolo '$name jana hai' to navigation shuru ho jayegi.")
    }

    private fun savedPlace(name: String): String? = placesPrefs().getString(name.trim().lowercase(), null)

    private fun navigate(placeRaw: String, modeRaw: String, avoidTolls: Boolean): ActionResult {
        val place = placeRaw.trim()
        if (place.isEmpty()) return fail("Kahan jana hai? Destination ka naam chahiye")
        val target = savedPlace(place) ?: place
        val mode = when (modeRaw.trim().lowercase()) {
            "walking", "walk", "paidal" -> "w"
            "bicycling", "cycle", "bike", "bicycle" -> "b"
            "two_wheeler", "two-wheeler", "scooter", "motorcycle", "bike_motor" -> "l"
            "transit", "bus", "train" -> "r"
            else -> "d"
        }
        // google.navigation starts turn-by-turn from the phone's CURRENT position (= "yahan se").
        val q = StringBuilder("google.navigation:q=").append(Uri.encode(target)).append("&mode=").append(mode)
        if (avoidTolls) q.append("&avoid=t")
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(q.toString())).setPackage("com.google.android.apps.maps")
        if (ex.launch(i)) return ok("Google Maps me '$place' tak ka live route shuru kar diya (yahan se). Mode: ${modeLabel(mode)}.")
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(target) + "&travelmode=" + travelMode(mode)))
        return if (ex.launch(fallback)) ok("Map me '$place' ka route khol diya.") else fail("Maps khul nahi paya")
    }

    private fun modeLabel(m: String) = when (m) { "w" -> "paidal"; "b" -> "cycle"; "l" -> "two-wheeler"; "r" -> "transit"; else -> "car" }
    private fun travelMode(m: String) = when (m) { "w" -> "walking"; "b", "l" -> "bicycling"; "r" -> "transit"; else -> "driving" }

    private fun nearby(categoryRaw: String): ActionResult {
        val c = categoryRaw.trim()
        if (c.isEmpty()) return fail("Kya dhoondhna hai? (petrol pump, hospital, ATM ...)")
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode("$c near me"))).setPackage("com.google.android.apps.maps")
        if (ex.launch(i)) return ok("Maps me paas ke '$c' dikha diye.")
        return if (ex.launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode("$c near me"))))) ok("Map me '$c' khol diya.") else fail("Maps khul nahi paya")
    }

    @Suppress("DEPRECATION")
    private fun distanceTo(placeRaw: String): ActionResult {
        val place = placeRaw.trim()
        if (place.isEmpty()) return fail("Kis jagah tak ki doori? Naam chahiye")
        ensurePermission()?.let { return it }
        val here = currentLocation() ?: return fail("Abhi ki location nahi mili, GPS ON karo.")
        val target = savedPlace(place) ?: place
        val dest: Location = try {
            val parts = target.split(',')
            val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
            val lng = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (parts.size == 2 && lat != null && lng != null) Location("saved").apply { latitude = lat; longitude = lng }
            else {
                val a = Geocoder(app, Locale.getDefault()).getFromLocationName(target, 1)?.firstOrNull()
                    ?: return fail("'$place' map par nahi mila")
                Location("geo").apply { latitude = a.latitude; longitude = a.longitude }
            }
        } catch (_: Exception) { return fail("'$place' ki jagah dhoondh nahi paya (internet check karo)") }
        val km = here.distanceTo(dest) / 1000.0
        // Straight-line distance; real road distance is usually 20-35% more.
        val road = km * 1.3
        val hours = road / 45.0
        val h = hours.toInt()
        val m = ((hours - h) * 60).toInt()
        return ok("'$place' yahan se seedhi line me lagbhag ${"%.0f".format(Locale.US, km)} km hai; sadak se ~${"%.0f".format(Locale.US, road)} km (andaza), car se karib ${if (h > 0) "$h ghante " else ""}$m minute. Exact route ke liye navigate_to use karo.")
    }

    // ------------------------------------------------------------------ sending a location

    private fun appKind(raw: String): String {
        val a = raw.trim().lowercase()
        return when {
            a.contains("business") || a.contains("w4b") -> "wa_business"
            a.contains("messenger") || a.contains("facebook") || a.contains("fb") -> "messenger"
            else -> "whatsapp"
        }
    }

    private fun sendLocationMessage(appRaw: String, contact: String, message: String): ActionResult {
        if (contact.isBlank()) return fail("Kisko bhejna hai? Contact ka naam chahiye")
        ensurePermission()?.let { return it }
        val l = currentLocation() ?: return fail("Location nahi mili. Phone ka Location (GPS) ON karke dobara try karo.")
        val text = locationText(l, message)
        return when (appKind(appRaw)) {
            "messenger" -> {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage("com.facebook.orca")
                if (ex.launch(i)) ok("Messenger me location ka link khul gaya; contact '$contact' user ko khud chunna hoga aur Send dabana hoga.")
                else fail("Messenger khul nahi paya")
            }
            else -> ex.sendWhatsApp(contact, text, appKind(appRaw) == "wa_business")
        }
    }

    private fun sendLiveLocation(appRaw: String, contact: String, minutesRaw: Int): ActionResult {
        if (contact.isBlank()) return fail("Kisko live location bhejni hai? Contact ka naam chahiye")
        ensurePermission()?.let { return it }
        val minutes = if (minutesRaw <= 0) 60 else minutesRaw
        val svc = UltronAccessibilityService.instance ?: return ex.needAccessibility()
        val kind = appKind(appRaw)
        return when (kind) {
            "messenger" -> messengerLive(svc, contact)
            else -> {
                val chat = ex.openWhatsAppChat(contact, "", kind == "wa_business")
                if (chat is ActionResult) return chat
                chat as ActionExecutor.ChatOpen
                if (!svc.waitForPackage(chat.pkg, 9000)) return fail("WhatsApp screen par nahi aaya")
                Thread.sleep(900)
                whatsappLive(svc, chat.pkg, chat.who, minutes)
            }
        }
    }

    private fun clickText(svc: UltronAccessibilityService, pkg: String?, vararg labels: String, wait: Long = 4000): Boolean {
        val end = System.currentTimeMillis() + wait
        while (System.currentTimeMillis() < end) {
            for (l in labels) {
                val n = svc.findByText(l, pkg)
                if (n != null && svc.click(n)) return true
            }
            Thread.sleep(250)
        }
        return false
    }

    private fun permissionDialogOpen(svc: UltronAccessibilityService): Boolean =
        svc.currentPackage()?.contains("permissioncontroller") == true

    private fun whatsappLive(svc: UltronAccessibilityService, pkg: String, who: String, minutes: Int): ActionResult {
        val attach = svc.waitFor(9000) {
            svc.findById("$pkg:id/input_attach_button", pkg) ?: svc.findById("$pkg:id/attach_button", pkg) ?: svc.findByText("Attach", pkg)
        } ?: return fail("WhatsApp me Attach (pin) button nahi mila")
        if (!svc.click(attach)) return fail("Attach button dab nahi paya")
        if (!clickText(svc, pkg, "Location", wait = 5000)) return fail("Attach menu me 'Location' nahi mila")
        if (permissionDialogOpen(svc)) return fail("Android location permission maang raha hai. User 'While using the app' / Allow dabaye, phir command dobara bole.")
        if (!clickText(svc, pkg, "Share live location", wait = 9000)) {
            return fail("'Share live location' option nahi mila. WhatsApp ko Location permission (Allow all the time / While using) dena padega.")
        }
        // First-time info card / consent: WhatsApp's own "Continue".
        clickText(svc, pkg, "Continue", wait = 2200)
        if (permissionDialogOpen(svc)) return fail("Android location permission maang raha hai. User Allow dabaye, phir command dobara bole.")
        val label = when { minutes <= 15 -> "15 minutes"; minutes <= 60 -> "1 hour"; else -> "8 hours" }
        clickText(svc, pkg, label, wait = 3000)
        val send = svc.waitFor(6000) { svc.findById("$pkg:id/send", pkg) ?: svc.findByText("Send", pkg) }
            ?: return fail("Live location ka Send button nahi mila")
        if (!svc.click(send)) return fail("Send button dab nahi paya")
        val shared = svc.waitFor(7000) { svc.findByText("Stop sharing", pkg) ?: svc.findByText("Live location", pkg) }
        return if (shared != null) ok("'$who' ko $label ke liye live location bhej di.")
        else ok("'$who' ko live location bhejne ke liye Send dabaya; confirm nahi ho paya, user chat me ek baar check kar le.")
    }

    /** Best effort: Messenger's layout changes often, so every step is optional and the result says honestly what happened. */
    private fun messengerLive(svc: UltronAccessibilityService, contact: String): ActionResult {
        val pkg = "com.facebook.orca"
        val launch = app.packageManager.getLaunchIntentForPackage(pkg) ?: return fail("Messenger is phone me install nahi hai")
        if (!ex.launch(launch)) return fail("Messenger khul nahi paya")
        if (!svc.waitForPackage(pkg, 9000)) return fail("Messenger screen par nahi aaya")
        Thread.sleep(800)
        if (!clickText(svc, pkg, "Search", wait = 5000)) return fail("Messenger me Search nahi mila")
        val box = svc.waitFor(4000) { svc.findEditable(pkg) } ?: return fail("Messenger search box nahi mila")
        svc.setText(box, contact)
        Thread.sleep(1500)
        val hit = svc.waitFor(5000) {
            svc.findNodes(pkg) { n -> n.text?.toString()?.contains(contact, true) == true && n.className?.toString()?.contains("EditText") != true }.firstOrNull()
        } ?: return fail("Messenger me '$contact' nahi mila")
        if (!svc.click(hit)) return fail("Messenger chat khul nahi payi")
        Thread.sleep(1200)
        if (!clickText(svc, pkg, "More", "Open more actions", "Open more", wait = 5000)) return fail("Messenger ka '+' menu nahi mila")
        if (!clickText(svc, pkg, "Location", wait = 4000)) return fail("Messenger me 'Location' nahi mila")
        if (permissionDialogOpen(svc)) return fail("Android location permission maang raha hai. User Allow dabaye, phir command dobara bole.")
        if (!clickText(svc, pkg, "Share live location", "Live location", "Start sharing", wait = 6000)) {
            return fail("Messenger me 'live location' option nahi mila (is version me alag ho sakta hai).")
        }
        clickText(svc, pkg, "Start sharing", "Share", "Send", wait = 3000)
        return ok("Messenger me '$contact' ke liye live location share karne ke steps chala diye; user chat me ek baar check kar le.")
    }

    private fun stopLiveLocation(appRaw: String, contact: String): ActionResult {
        if (contact.isBlank()) return fail("Kiske chat me live location band karni hai? Contact ka naam chahiye")
        val svc = UltronAccessibilityService.instance ?: return ex.needAccessibility()
        val kind = appKind(appRaw)
        if (kind == "messenger") return fail("Messenger me live location band karne ke liye chat khol kar 'Stop sharing' khud dabana hoga.")
        val chat = ex.openWhatsAppChat(contact, "", kind == "wa_business")
        if (chat is ActionResult) return chat
        chat as ActionExecutor.ChatOpen
        if (!svc.waitForPackage(chat.pkg, 9000)) return fail("WhatsApp screen par nahi aaya")
        Thread.sleep(900)
        if (!clickText(svc, chat.pkg, "Stop sharing", wait = 6000)) return fail("'${chat.who}' ke chat me chalti hui live location nahi mili")
        clickText(svc, chat.pkg, "Stop", wait = 3000)
        return ok("'${chat.who}' ke liye live location sharing band kar di.")
    }

    // ------------------------------------------------------------------ emergency

    private fun emergencyPrefs() = app.getSharedPreferences("ultron_places", Context.MODE_PRIVATE)

    private fun setEmergency(namesRaw: String): ActionResult {
        val names = namesRaw.split(',', '&').map { it.trim() }.filter { it.isNotBlank() }.take(3)
        if (names.isEmpty()) return fail("Emergency contact ka naam chahiye (max 3)")
        emergencyPrefs().edit().putString("__emergency__", names.joinToString("|")).apply()
        return ok("Emergency contacts save ho gaye: ${names.joinToString(", ")}.")
    }

    private fun sendEmergency(): ActionResult {
        val names = emergencyPrefs().getString("__emergency__", "").orEmpty().split('|').filter { it.isNotBlank() }
        if (names.isEmpty()) return fail("Emergency contact set nahi hai. Pehle bolo: 'emergency contact Papa set karo'.")
        ensurePermission()?.let { return it }
        val l = currentLocation() ?: return fail("Location nahi mili. GPS ON karo.")
        val text = locationText(l, "🆘 Emergency! Mujhe madad chahiye. Meri abhi ki location:")
        val results = names.map { n -> n to ex.sendWhatsApp(n, text) }
        val okNames = results.filter { it.second.ok }.map { it.first }
        val bad = results.filter { !it.second.ok }
        return if (okNames.isNotEmpty())
            ok("Emergency location ${okNames.joinToString(", ")} ko bhej di." + if (bad.isNotEmpty()) " ${bad.joinToString(", ") { it.first }} ko nahi ja payi: ${bad.first().second.message}" else "")
        else fail("Emergency location kisi ko nahi ja payi: ${bad.first().second.message}")
    }

    companion object {
        val NAMES = setOf(
            "get_my_location", "distance_to", "nearby_search", "save_place", "set_emergency_contact",
            "send_location_message", "send_live_location", "stop_live_location", "send_emergency_location"
        )

        private fun str(d: String) = JSONObject().put("type", "STRING").put("description", d)
        private fun int(d: String) = JSONObject().put("type", "INTEGER").put("description", d)
        private fun fn(name: String, desc: String, props: JSONObject? = null, required: List<String> = emptyList()): JSONObject {
            val o = JSONObject().put("name", name).put("description", desc)
            if (props != null) o.put("parameters", JSONObject().put("type", "OBJECT").put("properties", props).put("required", JSONArray(required)))
            return o
        }

        /** Adds the location function declarations to [arr] (called from ActionExecutor). */
        fun declarations(arr: JSONArray) {
            val appDesc = str("whatsapp (default), whatsapp business, or messenger")
            arr.put(fn("send_live_location",
                "Share the user's LIVE location (real-time, moving) with a contact in WhatsApp, WhatsApp Business or Messenger, exactly like Attach > Location > Share live location. Use for 'Ajit ko mera live location bhejo'. Needs Accessibility ON. If the app is not named use whatsapp. If duration is not said use 60.",
                JSONObject().put("app", appDesc).put("contact_name", str("Saved contact name as the user said it"))
                    .put("duration_minutes", int("15, 60 or 480 (15 min / 1 hour / 8 hours)")),
                listOf("contact_name")))
            arr.put(fn("stop_live_location", "Stop sharing live location with a contact in WhatsApp / WhatsApp Business ('live location band karo').",
                JSONObject().put("app", appDesc).put("contact_name", str("Contact name")), listOf("contact_name")))
            arr.put(fn("send_location_message", "Send the user's CURRENT (one-time, not live) location as a Google Maps link text to a contact. Use when the user says 'meri location bhej do' without saying live.",
                JSONObject().put("app", appDesc).put("contact_name", str("Contact name")).put("message", str("Optional text before the link, e.g. 'Main yahan hoon'")),
                listOf("contact_name")))
            arr.put(fn("get_my_location", "Tell where the user is right now (address + coordinates). Use for 'main kahan hoon', 'meri location kya hai'."))
            arr.put(fn("distance_to", "Approximate distance and travel time from the user's current location to a place.",
                JSONObject().put("place", str("Place name or saved place")), listOf("place")))
            arr.put(fn("nearby_search", "Show places near the user on Google Maps, e.g. petrol pump, hospital, ATM, restaurant, pharmacy.",
                JSONObject().put("category", str("What to find nearby")), listOf("category")))
            arr.put(fn("save_place", "Save a named place (home, office, mandir ...). With no address it saves the user's current location.",
                JSONObject().put("name", str("Short name such as home or office")).put("address", str("Optional address; leave empty to use the current location")),
                listOf("name")))
            arr.put(fn("set_emergency_contact", "Save up to 3 emergency contact names (saved contacts) for send_emergency_location.",
                JSONObject().put("contact_names", str("Comma separated contact names")), listOf("contact_names")))
            arr.put(fn("send_emergency_location", "SOS: WhatsApp the user's current location with an emergency message to the saved emergency contacts. Only when the user clearly asks for emergency / SOS / madad."))
        }

        const val PROMPT = "\n\nLOCATION TOOLS: When the user asks to send their live location to someone (WhatsApp / WhatsApp Business / Messenger), " +
            "call send_live_location right away (default app whatsapp, default 60 minutes; if the contact name was not clearly heard ask once). " +
            "'meri location bhejo' without 'live' = send_location_message. 'Delhi / Kerala / Gujarat jana hai' or 'yahan se X jana hai, live location set karo' = navigate_to (live Maps route from where the user is); " +
            "you can NOT fake or change the phone's GPS location, say so if asked. Say a short confirmation only after the result is ok; if it fails, explain the reason simply."
    }
}
