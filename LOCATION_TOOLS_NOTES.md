# Location tools (Home > LOCATION)

Voice examples
- "Ajit ko WhatsApp par mera live location bhej do" -> send_live_location (WhatsApp / WhatsApp Business / Messenger, default 1 hour)
- "Prabhat ko meri location bhejo" -> send_location_message (Google Maps link)
- "Yahan se Delhi / Kerala / Gujarat jana hai" -> navigate_to (live Google Maps route from the current position; modes car/bike/walk/transit, avoid tolls)
- "Main kahan hoon" -> get_my_location, "Delhi kitni door hai" -> distance_to, "paas me petrol pump" -> nearby_search
- "home save karo" -> save_place; "home jana hai" -> navigate_to resolves saved places
- "Emergency contact Papa set karo" / "SOS bhejo" -> set_emergency_contact / send_emergency_location
- "Ajit ke liye live location band karo" -> stop_live_location

Notes
- Needs: Location permission, Accessibility ON (live location is tapped like a person would), Contacts permission.
- Sending a location to someone asks fingerprint/PIN first (AuthGate).
- Ultron does NOT fake/spoof GPS.
- WhatsApp's UI changes between versions; Messenger flow is best-effort and reports honestly if a step is missing.
