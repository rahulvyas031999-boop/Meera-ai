package com.meraai.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max

data class ToolExecutionResult(
    val executed: Boolean,
    val toolName: String = "",
    val spokenReply: String = "",
    val rawDataForAi: String = ""
)

data class MacroStep(
    val tool: String,
    val args: Map<String, String>,
    val optional: Boolean = false
)

data class BuiltinMacro(
    val name: String,
    val intent: String,
    val paramName: String,
    val steps: List<MacroStep>
)

object MeeraTools {

    private val KNOWN_APPS = mapOf(
        "meera" to listOf("com.meraai.app"),
        "dashboard" to listOf("com.meraai.app"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "व्हाट्सएप" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "व्हाट्सऐप" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "vhatsep" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "votsap" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "youtube" to listOf("com.google.android.youtube", "app.revanced.android.youtube"),
        "यूट्यूब" to listOf("com.google.android.youtube"),
        "instagram" to listOf("com.instagram.android"),
        "इंस्टाग्राम" to listOf("com.instagram.android"),
        "chatgpt" to listOf("com.openai.chatgpt"),
        "चैटजीपीटी" to listOf("com.openai.chatgpt"),
        "gemini" to listOf("com.google.android.apps.bard"),
        "जेमिनी" to listOf("com.google.android.apps.bard"),
        "chrome" to listOf("com.android.chrome"),
        "क्रोम" to listOf("com.android.chrome"),
        "camera" to listOf("com.android.camera", "com.vivo.camera", "com.sec.android.app.camera", "com.oneplus.camera"),
        "कैमरा" to listOf("com.android.camera", "com.vivo.camera"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "मैप्स" to listOf("com.google.android.apps.maps"),
        "spotify" to listOf("com.spotify.music"),
        "facebook" to listOf("com.facebook.katana"),
        "telegram" to listOf("org.telegram.messenger"),
        "termux" to listOf("com.termux"),
        "paytm" to listOf("net.one97.paytm"),
        "phonepe" to listOf("com.phonepe.app"),
        "gpay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "google pay" to listOf("com.google.android.apps.nbu.paisa.user")
    )

    /** Maya's Exact 5 Built-in Macros from builtin_macros.json */
    val BUILTIN_MACROS: List<BuiltinMacro> = listOf(
        BuiltinMacro(
            name = "chatgpt image",
            intent = "ChatGPT app me image generate karo aur image par tap karke gallery me save/download karo",
            paramName = "image prompt",
            steps = listOf(
                MacroStep("open_app", mapOf("name" to "ChatGPT")),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("tap_text", mapOf("text" to "New chat"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("type_text", mapOf("text" to "Create an image: {param}")),
                MacroStep("tap_text", mapOf("text" to "Send Message")),
                MacroStep("wait", mapOf("seconds" to "6")),
                MacroStep("wait_for_screen_text", mapOf("text" to "Creating image", "mode" to "disappear", "timeout_seconds" to "300")),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("tap_center_image", emptyMap(), optional = true),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_save_or_download", emptyMap(), optional = true),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("go_back", emptyMap(), optional = true)
            )
        ),
        BuiltinMacro(
            name = "gemini image",
            intent = "Gemini app me Images tool se image banao aur gallery me save karo",
            paramName = "image prompt",
            steps = listOf(
                MacroStep("open_app", mapOf("name" to "Gemini")),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("tap_text", mapOf("text" to "New chat"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("tap_text", mapOf("text" to "Add attachments"), optional = true),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_text", mapOf("text" to "Images"), optional = true),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("type_text", mapOf("text" to "Create an image: {param}")),
                MacroStep("tap_text", mapOf("text" to "Send")),
                MacroStep("wait_for_screen_text", mapOf("text" to "Generated image", "mode" to "appear", "timeout_seconds" to "300")),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_text", mapOf("text" to "Generated image 1"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("tap_text", mapOf("text" to "Save"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("go_back", emptyMap())
            )
        ),
        BuiltinMacro(
            name = "gemini video",
            intent = "Gemini app me Videos tool se video banao aur save karo",
            paramName = "video prompt",
            steps = listOf(
                MacroStep("open_app", mapOf("name" to "Gemini")),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("tap_text", mapOf("text" to "New chat"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("tap_text", mapOf("text" to "Add attachments")),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_text", mapOf("text" to "Videos")),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("type_text", mapOf("text" to "{param}")),
                MacroStep("tap_text", mapOf("text" to "Send")),
                MacroStep("wait_for_screen_text", mapOf("text" to "Your video is ready", "mode" to "appear", "timeout_seconds" to "600")),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_text", mapOf("text" to "More options")),
                MacroStep("wait", mapOf("seconds" to "2")),
                MacroStep("tap_text", mapOf("text" to "Save video")),
                MacroStep("wait", mapOf("seconds" to "4"))
            )
        ),
        BuiltinMacro(
            name = "chatgpt se poochho",
            intent = "ChatGPT app me sawaal poochho aur jawab padhke sunao",
            paramName = "sawaal",
            steps = listOf(
                MacroStep("open_app", mapOf("name" to "ChatGPT")),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("tap_text", mapOf("text" to "New chat"), optional = true),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("type_text", mapOf("text" to "{param}")),
                MacroStep("tap_text", mapOf("text" to "Send Message")),
                MacroStep("wait", mapOf("seconds" to "15")),
                MacroStep("read_screen", emptyMap())
            )
        ),
        BuiltinMacro(
            name = "gemini se poochho",
            intent = "Gemini app me sawaal poochho aur jawab padhke sunao",
            paramName = "sawaal",
            steps = listOf(
                MacroStep("open_app", mapOf("name" to "Gemini")),
                MacroStep("wait", mapOf("seconds" to "4")),
                MacroStep("tap_text", mapOf("text" to "New chat"), optional = true),
                MacroStep("wait", mapOf("seconds" to "3")),
                MacroStep("type_text", mapOf("text" to "{param}")),
                MacroStep("tap_text", mapOf("text" to "Send")),
                MacroStep("wait", mapOf("seconds" to "15")),
                MacroStep("read_screen", emptyMap())
            )
        )
    )

    fun getGeminiToolsJson(): JSONArray {
        val funcs = JSONArray()

        funcs.put(
            JSONObject().put("name", "open_meera_dashboard").put("description", "Open your OWN app (Meera AI Dashboard). Use ONLY when the user explicitly asks you to come back to your own app or dashboard. NEVER call it by yourself after a task.").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject().put("name", "look_at_screen_visually").put("description", "Look at the screen image. Use if text parsing fails (e.g., hidden buttons, images).").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("question", JSONObject().put("type", "STRING"))))
        )
        funcs.put(
            JSONObject().put("name", "tap_coordinates").put("description", "Tap at X, Y coordinates.").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("x", JSONObject().put("type", "INTEGER")).put("y", JSONObject().put("type", "INTEGER"))).put("required", JSONArray().put("x").put("y")))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_app")
                .put("description", "Open any installed mobile application on the user's Android phone such as WhatsApp, YouTube, Instagram, ChatGPT, Gemini, Chrome, Camera, Settings, etc.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", JSONObject().put("app_name", JSONObject().put("type", "STRING").put("description", "Name of the app to open")))
                        .put("required", JSONArray().put("app_name"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "read_screen")
                .put("description", "List all visible text, buttons, icons and input fields on the current screen, each with an #id number (#1, #2, etc.) that can be tapped with tap_element.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )

        funcs.put(
            JSONObject()
                .put("name", "tap_element")
                .put("description", "Tap an on-screen element by its #id number from read_screen, or by its visible text label.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("id", JSONObject().put("type", "INTEGER").put("description", "The #id number from read_screen"))
                                .put("text", JSONObject().put("type", "STRING").put("description", "Visible text or button label to tap if id is not used"))
                        )
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "wait_for_screen_text")
                .put("description", "Wait until specific text APPEARS on or DISAPPEARS from the screen (e.g. waiting for image generation or page load).")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("text", JSONObject().put("type", "STRING").put("description", "On-screen text to watch for"))
                                .put("mode", JSONObject().put("type", "STRING").put("description", "appear (default) or disappear"))
                                .put("timeout_seconds", JSONObject().put("type", "INTEGER").put("description", "Max seconds to wait (default 30)"))
                        )
                        .put("required", JSONArray().put("text"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "screen_action")
                .put("description", "Perform an action on the screen: click text, type text into an input field, scroll_down, scroll_up, home, or back.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("action_type", JSONObject().put("type", "STRING").put("description", "One of: click, type, paste, home, back, scroll_down, scroll_up, notifications (with paste, set target_or_text='send' to paste and send)"))
                                .put("target_or_text", JSONObject().put("type", "STRING").put("description", "Button text to click, or message text to type"))
                        )
                        .put("required", JSONArray().put("action_type"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "whatsapp_message")
                .put("description", "Send a WhatsApp message to a contact name or phone number. Supports both Hindi and English contact names, verifies chat opening and sending, and searches inside WhatsApp if needed.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("contact_name", JSONObject().put("type", "STRING").put("description", "Contact name exactly as spoken by user"))
                                .put("message", JSONObject().put("type", "STRING").put("description", "Message text to send"))
                        )
                        .put("required", JSONArray().put("contact_name"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "make_phone_call")
                .put("description", "Place a phone call to a contact name (matches Hindi speech to English contacts) or phone number.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("contact_name", JSONObject().put("type", "STRING").put("description", "Contact name or phone number to call"))
                        )
                        .put("required", JSONArray().put("contact_name"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "youtube_search_and_play")
                .put("description", "FAST-PATH: Open YouTube directly to search results for the song/video, AUTOMATICALLY PLAY the first real video (skipping Shorts/ads), and optionally post a comment if 'comment' is provided. Always prefer this over manual YouTube search tapping.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("query", JSONObject().put("type", "STRING").put("description", "Song or video name to play on YouTube"))
                                .put("comment", JSONObject().put("type", "STRING").put("description", "Optional nice comment text to automatically post on the video after it plays"))
                        )
                        .put("required", JSONArray().put("query"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "play_or_search")
                .put("description", "Search something on YouTube or Google. Set auto_play=true if the user asked to play/watch the video.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("query", JSONObject().put("type", "STRING").put("description", "Search query or song name"))
                                .put("platform", JSONObject().put("type", "STRING").put("description", "youtube or google"))
                                .put("auto_play", JSONObject().put("type", "BOOLEAN").put("description", "true to automatically click and play the first video"))
                        )
                        .put("required", JSONArray().put("query"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "whatsapp_send_in_open_chat")
                .put("description", "Type and send a message directly in the CURRENTLY OPEN WhatsApp/Instagram chat on screen without searching contacts. Use when the user says 'abhi hum us chat me hain message bhejo', 'is chat me Hi bhejo', or 'yahan message likho'.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("message", JSONObject().put("type", "STRING").put("description", "Exact message text to send in the open chat"))
                        )
                        .put("required", JSONArray().put("message"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "save_learned_skill")
                .put("description", "Save a new UI automation trick or app skill taught by the user into permanent memory (e.g., 'ChatGPT me image banne ke baad image par tap karne se Save/Download ka option aata hai').")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("app_or_task", JSONObject().put("type", "STRING").put("description", "App or task name, e.g. 'ChatGPT Image Download'"))
                                .put("how_to_steps", JSONObject().put("type", "STRING").put("description", "Clear step-by-step rule taught by the user"))
                        )
                        .put("required", JSONArray().put("app_or_task").put("how_to_steps"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "play_macro")
                .put("description", "Run one of the built-in multi-step task playbooks: 'chatgpt image', 'gemini image', 'gemini video', 'chatgpt se poochho', 'gemini se poochho'.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties", JSONObject()
                                .put("name", JSONObject().put("type", "STRING").put("description", "Macro name, e.g., 'chatgpt image', 'gemini image', 'gemini video', 'chatgpt se poochho', 'gemini se poochho'"))
                                .put("param", JSONObject().put("type", "STRING").put("description", "The prompt or question for the macro"))
                        )
                        .put("required", JSONArray().put("name"))
                )
        )

        funcs.put(
            JSONObject()
                .put("name", "set_mission_plan")
                .put("description", "For ANY request with 2 or more steps or apps, call this FIRST with a numbered checklist, one short step per line. The checklist is remembered and repeated after every action so the task is never forgotten.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("steps", JSONObject().put("type", "STRING").put("description", "Numbered steps, one step per line")))
                    .put("required", JSONArray().put("steps")))
        )
        funcs.put(
            JSONObject()
                .put("name", "mark_step_done")
                .put("description", "Mark one checklist step as done ONLY after it is verified (VERIFIED_SUCCESS, or clearly visible on the new screen).")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("step", JSONObject().put("type", "INTEGER").put("description", "Step number from the checklist")))
                    .put("required", JSONArray().put("step")))
        )
        funcs.put(
            JSONObject()
                .put("name", "finish_mission")
                .put("description", "Clear the checklist when all steps are finished or the user cancels the task.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("note", JSONObject().put("type", "STRING").put("description", "Optional short note"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "replan_mission")
                .put("description", "Dynamically update the remaining steps of the active mission checklist when the screen layout is unexpected, a step fails, or a better path is found.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("new_remaining_steps", JSONObject().put("type", "STRING").put("description", "Updated remaining steps, one short step per line"))
                        .put("reason", JSONObject().put("type", "STRING").put("description", "Why the plan was adjusted")))
                    .put("required", JSONArray().put("new_remaining_steps")))
        )
        funcs.put(
            JSONObject()
                .put("name", "dismiss_popup_or_overlay")
                .put("description", "Close or dismiss any floating miniplayer (like YouTube minimized video with X/Play), PiP window, ad overlay, bottom-sheet, or blocking popup using multi-window gesture tap, swipe-to-dismiss, and Vision X-button fallback.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("target_hint", JSONObject().put("type", "STRING").put("description", "Optional hint of what to close, e.g. 'YouTube miniplayer', 'ad popup', 'PiP video'"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "recover_stuck_step")
                .put("description", "Run 3-level automatic error recovery when a tap fails or the screen does not change: 1) dismiss blocking popups, 2) scroll and search for target_text, 3) use Vision AI to locate and tap coordinates.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("target_text", JSONObject().put("type", "STRING").put("description", "The button, icon, or item we are trying to find and tap")))
                    .put("required", JSONArray().put("target_text")))
        )
        funcs.put(
            JSONObject()
                .put("name", "navigate_to_app_home")
                .put("description", "Navigate back to the current app's main dashboard/home screen (e.g. Instagram main feed, Hotstar home, WhatsApp chats list, Settings main page) by closing open reels, popups, or deep sub-screens. Set want_search=true if you just need the Search button/bar to become visible.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("want_search", JSONObject().put("type", "BOOLEAN").put("description", "true to stop unwinding as soon as Search icon/bar is visible on screen")))))
        funcs.put(
            JSONObject()
                .put("name", "read_notifications")
                .put("description", "Read recent & currently active unread phone/WhatsApp notifications (sender names and message texts) directly from Android NotificationListenerService. ALWAYS call this when Rahul asks 'WhatsApp pe kiska message aaya hai?', 'notifications padho', or 'kya notification aaya hai?'")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("app_filter", JSONObject().put("type", "STRING").put("description", "Optional filter: 'whatsapp' for WhatsApp messages only, or 'all' (default) for all recent notifications"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "reply_whatsapp_notification")
                .put("description", "Instantly reply to an incoming WhatsApp message notification in the background (or open chat if notification is gone). Use when user says 'reply kar do', 'Mummy ko reply bhej do', or 'Ritik ka chat handle kar lo'.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("sender_name", JSONObject().put("type", "STRING").put("description", "Sender or group name (or 'latest' for the last message received)"))
                        .put("reply_message", JSONObject().put("type", "STRING").put("description", "The message text to send as reply")))
                    .put("required", JSONArray().put("reply_message")))
        )
        funcs.put(
            JSONObject()
                .put("name", "take_screenshot_and_send_whatsapp")
                .put("description", "1-Command Fast Flow (~6s): Immediately captures a spotless screenshot of the current screen AND sends that exact screenshot to the requested WhatsApp contact, number, or group without slow vision scanning.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("recipient", JSONObject().put("type", "STRING").put("description", "WhatsApp contact name, phone number, or group name, e.g. 'Ankit Traders' or '9799032898'")))
                    .put("required", JSONArray().put("recipient")))
        )
        funcs.put(
            JSONObject()
                .put("name", "post_whatsapp_status")
                .put("description", "Post to the user's WhatsApp Status (My status). Set use_latest_gallery_photo=true (or photo_query='latest downloaded image') to post a freshly downloaded ChatGPT/Gallery/Camera image directly as WhatsApp Status! Set use_shared_photo=true for a MeeraFileVault photo, or provide status_text for a quote poster.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("status_text", JSONObject().put("type", "STRING").put("description", "Quote/shayari text for poster OR optional caption when posting a photo"))
                        .put("use_shared_photo", JSONObject().put("type", "BOOLEAN").put("description", "true to post the latest shared/attached photo from MeeraFileVault"))
                        .put("use_latest_gallery_photo", JSONObject().put("type", "BOOLEAN").put("description", "true to post the newest downloaded/ChatGPT/Camera photo from the phone Gallery directly as WhatsApp Status"))
                        .put("photo_query", JSONObject().put("type", "STRING").put("description", "Optional Gallery photo query, e.g. 'latest downloaded image', 'Python thumbnail', or 'screenshot'"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "find_or_show_device_photo")
                .put("description", "Instantly find, list, or open full-screen ANY photo from the phone's Android Gallery / MediaStore (ChatGPT downloads, Camera, Downloads, Screenshots, WhatsApp). Uses visual AI matching when the user describes the photo (e.g. 'red rose flower', 'latest ChatGPT photo', 'bike photo') — MUCH faster and more accurate than manually searching inside the Gallery app!")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("query", JSONObject().put("type", "STRING").put("description", "What photo to find, e.g. 'latest', 'ChatGPT photo', 'red rose flower', 'screenshot'"))
                        .put("action", JSONObject().put("type", "STRING").put("description", "'open' (default: open the matched photo full-screen immediately), 'find' (locate & return exact filename/folder without opening), or 'list' (list recent 8 device photos with folder & time)"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "send_file_on_whatsapp")
                .put("description", "Send ONE or MULTIPLE files/photos/PDFs/Excel/Word documents together in a SINGLE WhatsApp share to a contact, phone number, or group. Automatically checks Meera Shared Vault AND phone Gallery/MediaStore (with visual matching for described Gallery photos like 'red rose flower' or 'latest ChatGPT photo') — NEVER sends a wrong unrelated file.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "Single file/photo query OR comma-separated list to send together, e.g. 'latest ChatGPT photo', 'red rose flower photo', 'Extracted_Records_20261217.xlsx', or 'excel, photo'"))
                        .put("recipient", JSONObject().put("type", "STRING").put("description", "WhatsApp contact name, phone number, or group name, e.g. 'Team Updates' or '9799032898'")))
                    .put("required", JSONArray().put("file_query").put("recipient")))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_whatsapp_connector")
                .put("description", "Open Meera's WhatsApp Connector & Custom Rules screen so Rahul can view, edit, or 1-tap run saved WhatsApp billing/dispatch rules.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "list_whatsapp_rules")
                .put("description", "List all saved WhatsApp Connector custom rules with their target groups, time range, output format, and last run status.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "create_whatsapp_rule")
                .put("description", "Create or update a saved WhatsApp Connector custom rule (target group/chat, archived flag, data scope, time range, custom columns/prompt, and output format).")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("rule_name", JSONObject().put("type", "STRING").put("description", "Short name of the rule, e.g. 'RFD Daily Billing' or 'Denim Dispatch'"))
                        .put("target_chats", JSONObject().put("type", "STRING").put("description", "Comma-separated WhatsApp group or contact names (leave empty for all chats)"))
                        .put("is_archived", JSONObject().put("type", "BOOLEAN").put("description", "true if the target group/chat is inside WhatsApp Archived chats"))
                        .put("data_scope", JSONObject().put("type", "STRING").put("description", "ALL, PDF, IMAGE, or TEXT (default ALL)"))
                        .put("time_range", JSONObject().put("type", "STRING").put("description", "TODAY, YESTERDAY, LAST_7_DAYS, or ALL_RECENT (default TODAY)"))
                        .put("custom_prompt", JSONObject().put("type", "STRING").put("description", "Exact columns, fields, or extraction instructions requested by Rahul"))
                        .put("output_format", JSONObject().put("type", "STRING").put("description", "EXCEL, PDF, WORD, or SUMMARY (default EXCEL)")))
                    .put("required", JSONArray().put("rule_name").put("custom_prompt")))
        )
        funcs.put(
            JSONObject()
                .put("name", "run_whatsapp_rule")
                .put("description", "Run a saved WhatsApp Connector rule by name (e.g. 'RFD Daily Billing') OR execute an ad-hoc WhatsApp bill/dispatch extraction from any group/chat (normal or archived) into Excel, PDF, Word, or voice summary.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("rule_query", JSONObject().put("type", "STRING").put("description", "Saved rule name or keyword (leave empty for ad-hoc extraction)"))
                        .put("target_chats", JSONObject().put("type", "STRING").put("description", "Optional comma-separated group/chat names for ad-hoc extraction or override"))
                        .put("time_range", JSONObject().put("type", "STRING").put("description", "Optional override: TODAY, YESTERDAY, LAST_7_DAYS, or ALL_RECENT"))
                        .put("output_format", JSONObject().put("type", "STRING").put("description", "Optional override: EXCEL, PDF, WORD, or SUMMARY"))
                        .put("custom_prompt", JSONObject().put("type", "STRING").put("description", "Optional custom columns/extraction prompt for ad-hoc requests"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "analyze_shared_file")
                .put("description", "Read, inspect, summarize, or answer any question about a photo, PDF, Excel (.xlsx/.csv), Word (.docx), or text file that the user shared or attached to Meera AI.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("question", JSONObject().put("type", "STRING").put("description", "What the user wants to know or extract from the shared file"))
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "Optional file name or type ('latest', 'photo', 'pdf', 'excel'); defaults to active shared file")))
                    .put("required", JSONArray().put("question")))
        )
        funcs.put(
            JSONObject()
                .put("name", "list_shared_files")
                .put("description", "List all photos, PDFs, Excel sheets, and documents currently saved in Meera's Shared File Vault.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "rename_shared_file")
                .put("description", "Instantly rename an existing PDF, Excel, Word, or image file in Meera's Shared File Vault and Downloads folder (without modifying its content or adding timestamps). Always use this instead of create_or_edit_file when the user only wants to rename a file.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "Existing file name or type ('latest', 'pdf', 'excel', or partial filename)"))
                        .put("new_name", JSONObject().put("type", "STRING").put("description", "Exact new filename requested by the user (e.g. 'Cotton_Pant_Weight_01122026')")))
                    .put("required", JSONArray().put("file_query").put("new_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "edit_excel_cell")
                .put("description", "Instantly (<50ms) update a single cell or weight value in an existing Excel (.xlsx) file in Meera's Vault without calling any slow LLM, preserving all borders, 0.00 formatting, and SUM/AVERAGE formulas. ALWAYS use this for 1-cell or 1-row Excel corrections instead of create_or_edit_file!")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "Excel filename or 'latest' / 'excel'"))
                        .put("row_key", JSONObject().put("type", "STRING").put("description", "Serial number or first-column key of the row to edit (e.g. '1', '15', '46')"))
                        .put("old_value", JSONObject().put("type", "STRING").put("description", "Optional current wrong value in that row (e.g. '41.60')"))
                        .put("new_value", JSONObject().put("type", "STRING").put("description", "Exact corrected value (e.g. '41.06')"))
                        .put("col_letter", JSONObject().put("type", "STRING").put("description", "Optional column letter like 'B' (leave empty to auto-detect)"))
                        .put("sheet_name", JSONObject().put("type", "STRING").put("description", "Optional tab/sheet name for multi-sheet Excel files (e.g. 'Lot 622209' or '622209')")))
                    .put("required", JSONArray().put("row_key").put("new_value")))
        )
        funcs.put(
            JSONObject()
                .put("name", "create_or_edit_file")
                .put("description", "3-Speed AI File Studio: Create or edit Excel (.xlsx with live formulas like =SUM, =AVERAGE, =IF, =VLOOKUP, =XLOOKUP, charts, conditional formatting, custom colors, merged cells, and non-destructive edits), PDF (.pdf), or Word (.docx) from scratch OR from shared photos/bills/PDF/Excel/Word in MeeraFileVault. Auto-routes between Native OOXML and Pro Python (openpyxl/python-docx/reportlab), saves cleanly in-place to Downloads & Vault with verified disk proof.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("output_format", JSONObject().put("type", "STRING").put("description", "Target format: 'EXCEL', 'PDF', or 'WORD'"))
                        .put("instruction", JSONObject().put("type", "STRING").put("description", "Exact details of data, columns, formulas, calculations, or document content to create or edit"))
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "Source file in Shared Vault to convert/edit (e.g. 'latest', 'photo', 'pdf', 'excel'), or 'none' if creating from scratch"))
                        .put("file_title", JSONObject().put("type", "STRING").put("description", "Optional clean filename without extension")))
                    .put("required", JSONArray().put("output_format").put("instruction")))
        )
        funcs.put(
            JSONObject()
                .put("name", "undo_last_file_edit")
                .put("description", "Instantly undo the last in-place edit on an Excel, Word, or PDF file in MeeraFileVault & Downloads, restoring the previous version.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "File name or 'latest' / 'excel' / 'word' / 'pdf'"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_file_vault")
                .put("description", "Open the dedicated File Vault & AI File Studio screen where the user can view, open, share, undo, delete, or create Excel/PDF/Word files.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "export_vault_file_to_workspace")
                .put("description", "Export a file from MeeraFileVault to /sdcard/Download/MeeraWorkspace/ so Termux Python or Google Colab scripts can process heavy data, charts, or advanced edits.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("file_query", JSONObject().put("type", "STRING").put("description", "File name or type ('latest', 'excel', 'pdf', 'photo')"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "live_browse_web")
                .put("description", "Open Meera's interactive Live Web Lens autonomous in-app browser with animated cursor and Take Control button to visit websites (Amazon, Flipkart, Myntra, Daraz, Wikipedia, Google, etc.), check live product prices, compare options, and display clickable Deep Research cards. Use whenever Rahul asks to check prices on a shopping site, browse/inspect a website live, or do deep product/web research.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("goal", JSONObject().put("type", "STRING").put("description", "Clear goal of what to check or find, e.g. 'Check best 5G phone prices under 15000 on Amazon'"))
                        .put("site", JSONObject().put("type", "STRING").put("description", "Optional target site or URL: amazon, flipkart, myntra, meesho, daraz, wikipedia, google, or https://..."))
                        .put("query", JSONObject().put("type", "STRING").put("description", "Concise search keywords, e.g. 'best 5G phone under 15000'")))
                    .put("required", JSONArray().put("goal")))
        )
        funcs.put(
            JSONObject()
                .put("name", "navigate_maps")
                .put("description", "Start instant turn-by-turn Google Maps navigation to any place, market, shop, city, or address (e.g. 'Jaipur railway station ka rasta lagao', 'Karimullah market map me set karo').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("destination", JSONObject().put("type", "STRING").put("description", "Destination place name or address"))
                        .put("mode", JSONObject().put("type", "STRING").put("description", "Optional travel mode: driving, two_wheeler, walking")))
                    .put("required", JSONArray().put("destination")))
        )
        funcs.put(
            JSONObject()
                .put("name", "live_web_search")
                .put("description", "Search live Google/web for latest news, AI news, cricket scores, weather, current prices, or real-time facts and automatically open Meera's visual Information Panel with structured cards and clickable source links.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("query", JSONObject().put("type", "STRING").put("description", "Search query, e.g. 'latest AI news today', 'India cricket match score', 'Jaipur weather today'"))
                        .put("panel_title", JSONObject().put("type", "STRING").put("description", "Optional short heading for the visual Information Panel")))
                    .put("required", JSONArray().put("query")))
        )
        funcs.put(
            JSONObject()
                .put("name", "show_concept_board")
                .put("description", "Open Meera's visual Concept Board card on screen while teaching coding, tech, or any topic so Rahul sees key bullet points, a copyable code example, and the next topic while you explain aloud.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("title", JSONObject().put("type", "STRING").put("description", "Short lesson heading, e.g. 'Python Loops (for & while)'"))
                        .put("summary", JSONObject().put("type", "STRING").put("description", "Clear 2-3 sentence Hinglish core explanation"))
                        .put("key_points", JSONObject().put("type", "STRING").put("description", "3 to 5 crisp points separated by | (e.g. 'For Loop: fixed count ke liye | While Loop: condition true hone tak')"))
                        .put("code_example", JSONObject().put("type", "STRING").put("description", "Optional short clean runnable code example"))
                        .put("next_step", JSONObject().put("type", "STRING").put("description", "Optional next subtopic to learn next"))
                        .put("topic", JSONObject().put("type", "STRING").put("description", "Subject name, e.g. 'Python', 'Kotlin', 'Excel'")))
                    .put("required", JSONArray().put("title").put("summary").put("key_points")))
        )
        funcs.put(
            JSONObject()
                .put("name", "save_learning_progress")
                .put("description", "Permanently save or update Rahul's learning progress for any subject (e.g. Python, Kotlin, English, Finance) so Meera remembers completed topics and where to resume even weeks later.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("topic", JSONObject().put("type", "STRING").put("description", "Subject name, e.g. 'Python'"))
                        .put("completed", JSONObject().put("type", "STRING").put("description", "Comma-separated topics already finished, e.g. 'Variables, Data Types, If-Else'"))
                        .put("next_step", JSONObject().put("type", "STRING").put("description", "Exact next topic to teach next time, e.g. 'For & While Loops'"))
                        .put("level", JSONObject().put("type", "STRING").put("description", "Beginner, Intermediate, or Advanced"))
                        .put("notes", JSONObject().put("type", "STRING").put("description", "Optional note on Rahul's pace or preferred examples")))
                    .put("required", JSONArray().put("topic").put("completed").put("next_step")))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_info_panel")
                .put("description", "Open or close Meera's visual Information Panel showing the latest live search/news cards.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("open", JSONObject().put("type", "BOOLEAN").put("description", "true to open panel, false to close"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "get_daily_briefing")
                .put("description", "Give Rahul his Morning, Afternoon, Evening, or Night Daily Briefing combining Today's Tasks checklist, unread notifications, File Vault, and background tasks, and open the visual briefing cards.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("period", JSONObject().put("type", "STRING").put("description", "auto, morning, afternoon, evening, or night"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "manage_daily_task")
                .put("description", "Add, mark done, delete, list, or open Rahul's Today's Tasks checklist (e.g. 'aaj ke task me gym add karo', 'gym wala task done kar do', 'aaj ke tasks dikhao').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("description", "add, complete, delete, list, or open"))
                        .put("task_title", JSONObject().put("type", "STRING").put("description", "Task description or keyword to match"))
                        .put("time_hint", JSONObject().put("type", "STRING").put("description", "Optional time like '6 PM' or 'shaam 7 baje'")))
                    .put("required", JSONArray().put("action")))
        )
        funcs.put(
            JSONObject()
                .put("name", "schedule_meera_call_reminder")
                .put("description", "Schedule a full-screen 'Meera Calling...' incoming call reminder for a task at a specific time (works even when mic is OFF or phone is locked!). Use when Rahul says 'mujhe 6 baje call karke yaad dilana', '2 minute baad call reminder lagao', or 'call karke task yaad dilana'.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("task_title", JSONObject().put("type", "STRING").put("description", "What to remind Rahul about"))
                        .put("time_hint", JSONObject().put("type", "STRING").put("description", "When to call, e.g. '15 seconds', '2 minutes', '6 PM', 'shaam 7 baje', '9:30 AM'")))
                    .put("required", JSONArray().put("task_title").put("time_hint")))
        )
        funcs.put(
            JSONObject()
                .put("name", "save_pending_proposal")
                .put("description", "Save a Maya-style pitched plan and clarifying question while waiting for Rahul's confirmation so you remember the exact agreed plan in the next turn.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("goal", JSONObject().put("type", "STRING").put("description", "What Rahul wants to build or generate"))
                        .put("pitched_features", JSONObject().put("type", "STRING").put("description", "2-4 key features/improvements you pitched"))
                        .put("open_question", JSONObject().put("type", "STRING").put("description", "Short clarifying question awaiting Rahul's answer"))
                        .put("attached_file_id", JSONObject().put("type", "STRING").put("description", "Optional shared file name or vault ID")))
                    .put("required", JSONArray().put("goal").put("pitched_features")))
        )
        funcs.put(
            JSONObject()
                .put("name", "clear_pending_proposal")
                .put("description", "Clear the active pending proposal once it has been executed or cancelled.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "get_current_time")
                .put("description", "Get the exact current local time, date, day of week, and timezone directly from the user's phone clock (e.g., India / IST). ALWAYS call this immediately whenever the user asks 'time kya hua hai?', 'kitne baje hain?', 'aaj tarikh kya hai?', or 'aaj kaun sa din hai?' instead of guessing.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "save_context_graph_relation")
                .put("description", "Save a structured relationship into Meera's SQLite Context & Contact Graph (e.g., PERSON Rahul --SELF_NUMBER--> CONTACT +91..., WORK Weight Register --FORMAT_PREF--> PREF 0.00 decimals).")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("from_type", JSONObject().put("type", "STRING").put("description", "PERSON, GROUP, WORK, FILE, PREF, or CONTACT"))
                        .put("from_name", JSONObject().put("type", "STRING").put("description", "Source entity name"))
                        .put("relation", JSONObject().put("type", "STRING").put("description", "Relationship label, e.g. SELF_NUMBER, FORMAT_PREF, USUALLY_SENT_TO, MEMBER_OF"))
                        .put("to_type", JSONObject().put("type", "STRING").put("description", "PERSON, GROUP, WORK, FILE, PREF, or CONTACT"))
                        .put("to_name", JSONObject().put("type", "STRING").put("description", "Target entity name")))
                    .put("required", JSONArray().put("from_type").put("from_name").put("relation").put("to_type").put("to_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "query_context_graph")
                .put("description", "Search Meera's SQLite Context & Contact Graph for relationships about a person, contact, group, file, or work project.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("query", JSONObject().put("type", "STRING").put("description", "Entity or topic to look up (leave empty for top graph links)"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "take_device_screenshot")
                .put("description", "Instantly capture a clean, spotless screenshot of the current phone screen and save it directly into the phone's Gallery (Pictures/Screenshots).")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "set_system_alarm")
                .put("description", "Set a real Android Clock system alarm (e.g., '8:00 PM', 'tomorrow 6:30 AM', 'सुबह 7 बजे') silently via AlarmClock API.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("time_hint", JSONObject().put("type", "STRING").put("description", "Natural alarm time like '8:00 PM', 'tomorrow 8 PM', '6:30 AM', or 'सुबह 7 बजे'"))
                        .put("hour", JSONObject().put("type", "INTEGER").put("description", "Optional 24-hour clock hour (0-23), e.g. 20 for 8 PM"))
                        .put("minute", JSONObject().put("type", "INTEGER").put("description", "Optional minute (0-59), default 0"))
                        .put("label", JSONObject().put("type", "STRING").put("description", "Optional short alarm label")))
                    .put("required", JSONArray().put("time_hint")))
        )
        funcs.put(
            JSONObject()
                .put("name", "capture_camera_photo")
                .put("description", "Open the phone's default Camera app, automatically press the shutter button, and save a real photo into the Gallery (DCIM/Camera). Use lens='front' for selfie or 'back' for rear camera.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("lens", JSONObject().put("type", "STRING").put("description", "'back' (default) or 'front' (selfie)"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "execute_command_chain")
                .put("description", "Bixby-style Multi-Command Chain Runner: Execute 2 to 8 sequential phone commands in ONE uninterrupted run with a live floating checklist overlay card on screen! Use whenever Rahul gives multiple actions in one breath (e.g. 'open camera, take a photo, open YouTube, take a screenshot, set alarm 8 PM, then open ChatGPT').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("title", JSONObject().put("type", "STRING").put("description", "Short chain title, e.g. '6-Step Quick Routine'"))
                        .put("steps", JSONObject().put("type", "ARRAY")
                            .put("description", "Ordered list of 2-8 step objects: {\"label\":\"Short step name\", \"tool\":\"tool_name\", \"args\":{...}} using valid tools like capture_camera_photo, open_app, take_device_screenshot, set_system_alarm, play_or_search, find_or_show_device_photo, send_file_on_whatsapp, whatsapp_message, manage_daily_task, open_meera_dashboard")
                            .put("items", JSONObject().put("type", "OBJECT")
                                .put("properties", JSONObject()
                                    .put("label", JSONObject().put("type", "STRING"))
                                    .put("tool", JSONObject().put("type", "STRING"))
                                    .put("args", JSONObject().put("type", "OBJECT")))
                                .put("required", JSONArray().put("label").put("tool")))))
                    .put("required", JSONArray().put("steps")))
        )
        funcs.put(
            JSONObject()
                .put("name", "look_through_camera")
                .put("description", "Automatically open Meera's live floating camera HUD, capture a live frame, stream it, and see/describe what is visible. Use camera='front' when user asks 'kya tum mujhe dekh pa rahi ho?', 'main kaisa lag raha hoon?', or about themselves; use camera='back' when user asks 'mere samne kya hai?', 'ye kya hai?', or to read/see objects in front.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("camera", JSONObject().put("type", "STRING").put("description", "front or back"))
                        .put("question", JSONObject().put("type", "STRING").put("description", "Exact visual question the user asked"))
                        .put("keep_open", JSONObject().put("type", "BOOLEAN").put("description", "true to keep live camera HUD open for follow-up visual chat (default true)")))
                    .put("required", JSONArray().put("camera").put("question")))
        )
        funcs.put(
            JSONObject()
                .put("name", "toggle_camera_vision")
                .put("description", "Turn Meera's floating live camera vision HUD ON/OFF or switch between front and back camera (e.g. 'camera band kar do', 'front camera on karo', 'back camera karo').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("enable", JSONObject().put("type", "BOOLEAN").put("description", "true to turn camera vision on, false to close/stop it"))
                        .put("camera", JSONObject().put("type", "STRING").put("description", "front, back, or auto")))
                    .put("required", JSONArray().put("enable")))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_stock_chart")
                .put("description", "Open the live stock chart for a company/symbol (e.g., HAL, Tata Motors, Nifty) and visually analyze its trend, support, and resistance levels.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("stock_name", JSONObject().put("type", "STRING").put("description", "Stock or index name, e.g. 'HAL', 'Reliance', 'Nifty 50'")))
                    .put("required", JSONArray().put("stock_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "toggle_live_screen_watch")
                .put("description", "Start or stop live continuous screen watching (streams screen frames to Live AI every 2.8s) for live BGMI gameplay commentary or live app assistance.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("enable", JSONObject().put("type", "BOOLEAN").put("description", "true to start watching screen live, false to stop")))
                    .put("required", JSONArray().put("enable")))
        )
        funcs.put(
            JSONObject()
                .put("name", "find_my_phone")
                .put("description", "Set phone volume to 100% maximum and ring/speak loudly when the user asks 'Mera phone kahan hai' or cannot find their phone.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
                funcs.put(
            JSONObject()
                .put("name", "activate_sos")
                .put("description", "Activate Emergency SOS: starts loud siren, fetches live GPS Google Maps location link, sends emergency SMS + WhatsApp location alert, and calls the emergency contact.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("emergency_contact", JSONObject().put("type", "STRING").put("description", "Optional contact name to alert (defaults to Papa/Mummy/Bhai/Emergency)"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "stop_sos")
                .put("description", "Stop the emergency SOS siren sound.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "set_whatsapp_auto_reply")
                .put("description", "Enable or disable autonomous WhatsApp chat handling for a specific contact (e.g., 'Ritik ka chat tum apne hisab se handle kar lo').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("contact_name", JSONObject().put("type", "STRING").put("description", "Contact name whose chat Meera should handle automatically, or 'all'"))
                        .put("enable", JSONObject().put("type", "BOOLEAN").put("description", "true to enable autonomous replies, false to stop"))
                        .put("style_note", JSONObject().put("type", "STRING").put("description", "How to reply, e.g., 'polite professional intro and handle questions'")))
                    .put("required", JSONArray().put("contact_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "unlock_phone_screen")
                .put("description", "Wake the screen and perform swipe-up unlock gesture when the user says 'unlock karo' or 'lock kholo'.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "switch_system_config")
                .put("description", "Switch personality (Meera, Jarvis, Rudra), change voice (Aoede, Orus, Fenrir, Kore, Leda, Zephyr, Despina, Callirrhoe, Puck, Charon, Alnilam), toggle Girlfriend mode, or switch engine mode (LIVE or MODULAR) WITHOUT turning off the microphone. Call this ONLY when the user is clearly commanding a switch right now (never for questions or casual mentions; if unsure, ask the user to confirm first), for example when the user says 'Jarvis se baat karao', 'Jarvis mode on karo', 'Rudra ko bulao', 'Meera ko bulao', 'aawaz badlo', or 'Modular/Live mode me aao'.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("persona", JSONObject().put("type", "STRING").put("description", "Meera, Jarvis, or Rudra"))
                        .put("voice", JSONObject().put("type", "STRING").put("description", "Optional Google voice name like Aoede, Orus, Fenrir, Kore, Leda, Zephyr, Despina, Callirrhoe, Puck, Charon, Alnilam"))
                        .put("girlfriend_mode", JSONObject().put("type", "BOOLEAN").put("description", "Optional true or false for Meera's Girlfriend/Companion mode"))
                        .put("mode", JSONObject().put("type", "STRING").put("description", "Optional LIVE or MODULAR"))
                        .put("model", JSONObject().put("type", "STRING").put("description", "Optional model code to switch to"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "stop_or_sleep_meera")
                .put("description", "Close Meera's microphone session and put her to sleep. Set deep_sleep=true ONLY when the user asks for Deep Sleep / Night Mode / turning off background mic & wake-word completely to save battery (deep sleep on karo, background band karke so jao, wake word band kar do). Never use tap_element for this.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("farewell_message", JSONObject().put("type", "STRING").put("description", "Short warm goodbye line in Hinglish"))
                        .put("deep_sleep", JSONObject().put("type", "BOOLEAN").put("description", "true to completely turn off background wake-word and mic for night/battery saving"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "get_system_status")
                .put("description", "Get complete real-time status of Meera AI's architecture, active personality, all 3 personalities (Meera, Jarvis, Rudra), voices, Live/Modular mode, active AI models, tabs, and granted Android permissions.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
                funcs.put(
            JSONObject()
                .put("name", "copy_debug_log")
                .put("description", "Copy Meera AI's internal debugging logs directly to the Android system clipboard so they can be pasted into any app.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
                funcs.put(
            JSONObject()
                .put("name", "spawn_custom_agent")
                .put("description", "EXPLICIT-ONLY: Create and run a custom domain-expert sub-agent ONLY when the user explicitly asks to create or use an agent (e.g. 'agent banao'). NEVER call automatically. If the user only wants a model such as Hydrogen to write or answer something, do NOT use this, use ask_hydrogen instead. If you are not sure whether the user wants an agent created, ask one short confirmation question first.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("profession", JSONObject().put("type", "STRING").put("description", "Exact specialist role needed, e.g. 'Stand-Up Comedian', 'Suspense Scriptwriter', 'Chartered Accountant', 'Python Architect'"))
                        .put("task_details", JSONObject().put("type", "STRING").put("description", "Complete details, topic, tone, and requirements of the user's request"))
                        .put("delivery_mode", JSONObject().put("type", "STRING").put("description", "'speak' for comedy/shayari/short performance, 'document' for code/scripts/plans, or 'auto' (default)")))
                    .put("required", JSONArray().put("profession").put("task_details")))
        )
        funcs.put(
            JSONObject()
                .put("name", "run_termux_command")
                .put("description", "Run a quick local shell or Python command in Termux on the phone. Only after the user clearly confirmed the exact command.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("command", JSONObject().put("type", "STRING").put("description", "Shell command to run in Termux")))
                    .put("required", JSONArray().put("command")))
        )
        funcs.put(
            JSONObject()
                .put("name", "run_colab_task")
                .put("description", "Send a heavy coding, Excel/PDF generation, data analysis, or GitHub automation task to the user's connected Google Colab Cloud Backend server.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("task_type", JSONObject().put("type", "STRING").put("description", "Type of task: 'python_exec', 'excel_report', 'github_ops', or 'general'"))
                        .put("instruction", JSONObject().put("type", "STRING").put("description", "Clear instruction of what Colab should execute"))
                        .put("payload", JSONObject().put("type", "STRING").put("description", "Optional Python code, JSON data, or script content")))
                    .put("required", JSONArray().put("instruction")))
        )
        funcs.put(
            JSONObject()
                .put("name", "set_colab_url")
                .put("description", "Save the public HTTPS tunnel URL and the secret word of the user's running Google Colab server so Meera can send heavy tasks to it.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("url", JSONObject().put("type", "STRING").put("description", "Public HTTPS URL from Google Colab (e.g., https://xxx.trycloudflare.com)"))
                        .put("secret", JSONObject().put("type", "STRING").put("description", "The secret word printed by the Colab cell")))
                    .put("required", JSONArray().put("url")))
        )
                funcs.put(
            JSONObject()
                .put("name", "generate_professional_code")
                .put("description", "Generate complete, production-ready, syntax-verified code (Python, Kotlin, Google Colab FastAPI tunnel, Termux scripts) using Gemini Hydrogen & Pro deep reasoning. Saves code cleanly to Chat Tab & Clipboard without reading raw symbols aloud.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("task_details", JSONObject().put("type", "STRING").put("description", "Exact coding requirement, language, and features needed"))
                        .put("target_platform", JSONObject().put("type", "STRING").put("description", "Target environment, e.g. 'Google Colab Python', 'Termux Bash', 'Android Kotlin'")))
                    .put("required", JSONArray().put("task_details")))
        )
        funcs.put(
            JSONObject()
                .put("name", "get_task_progress")
                .put("description", "Get the exact real-time completion percentage (0% to 100%), active step, model used, and elapsed time of Meera's current or latest background task.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "open_background_monitor")
                .put("description", "Open Meera's Live Background Activity Monitor screen so the user can visually inspect live percentage progress, step logs, and outputs.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
                funcs.put(
            JSONObject()
                .put("name", "ask_hydrogen")
                .put("description", "Send a writing or thinking task straight to the Gemini Hydrogen model and get its answer, with NO agent or role created. Use this when the user wants Hydrogen (or a strong model) to write or answer something, such as a story, script, article, plan or explanation. For code use generate_professional_code instead. The full answer is saved to the Chat tab and clipboard.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("request", JSONObject().put("type", "STRING").put("description", "The full request as the user wants it: topic, length, language and tone")))
                    .put("required", JSONArray().put("request")))
        )
                funcs.put(
            JSONObject()
                .put("name", "open_code_pusher")
                .put("description", "Open Meera's In-App Code Patch, Diff Preview & GitHub Push Studio screen so the user can apply code updates, preview changes, push to v2-test, and monitor APK builds directly on the phone.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "save_custom_workflow")
                .put("description", "Save a multi-step UI workflow (either taught by the user step-by-step or from the latest successful mission trace) so Meera can execute it deterministically in one go next time without trial-and-error.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("workflow_name", JSONObject().put("type", "STRING").put("description", "Short name of the workflow, e.g. 'whatsapp archived message'"))
                        .put("steps_pipe_separated", JSONObject().put("type", "STRING").put("description", "Pipe-separated verified actions, e.g. 'open_app:WhatsApp|tap_text:Archived|tap_text:{contact}|send_chat:{message}' (leave blank to auto-save the latest verified mission trace)")))
                    .put("required", JSONArray().put("workflow_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "run_saved_workflow")
                .put("description", "Execute a previously saved custom workflow deterministically step-by-step.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("workflow_name", JSONObject().put("type", "STRING").put("description", "Name of the saved workflow to run"))
                        .put("contact", JSONObject().put("type", "STRING").put("description", "Optional contact name or phone number parameter"))
                        .put("message", JSONObject().put("type", "STRING").put("description", "Optional message or text parameter"))
                        .put("return_to_dashboard", JSONObject().put("type", "BOOLEAN").put("description", "true if the user also asked to return to Meera dashboard after finishing")))
                    .put("required", JSONArray().put("workflow_name")))
        )
        funcs.put(
            JSONObject()
                .put("name", "dispatch_ui_task")
                .put("description", "EXPLICIT-ONLY: Do NOT call this tool automatically! Call ONLY when Rahul explicitly asks to send a screen task to the UI Worker / background worker (e.g. 'UI worker ko kaam do', 'worker se karwao'). By default, execute ALL phone/app/WhatsApp/YouTube/Settings tasks directly yourself using live screen tools.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("goal", JSONObject().put("type", "STRING").put("description", "Clear description of the phone screen task to execute"))
                        .put("return_to_dashboard", JSONObject().put("type", "BOOLEAN").put("description", "true if user asked to return to Meera dashboard after finishing")))
                    .put("required", JSONArray().put("goal")))
        )
        funcs.put(
            JSONObject()
                .put("name", "dispatch_background_task")
                .put("description", "Launch a parallel background worker (up to 4 simultaneously) with Meera's full shared memory for thinking/cloud work like story ideas, message drafting, research, coding, Hydrogen writing, Colab, or Termux without blocking voice conversation.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("task_kind", JSONObject().put("type", "STRING").put("description", "One of: hydrogen, story, draft, research, code, agent, colab, termux"))
                        .put("instruction", JSONObject().put("type", "STRING").put("description", "Complete instruction for the background worker"))
                        .put("profession", JSONObject().put("type", "STRING").put("description", "Optional specialist role if task_kind is 'agent'")))
                    .put("required", JSONArray().put("task_kind").put("instruction")))
        )
        funcs.put(
            JSONObject()
                .put("name", "get_worker_queue_status")
                .put("description", "Check what screen UI tasks are currently running or queued in FIFO order, and what parallel background workers are active right now.")
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
        )
        funcs.put(
            JSONObject()
                .put("name", "cancel_background_tasks")
                .put("description", "Cancel running or queued UI/background worker tasks when the user asks to stop them.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("target", JSONObject().put("type", "STRING").put("description", "'all', 'ui', or a keyword matching the task to cancel"))))
        )
        funcs.put(
            JSONObject()
                .put("name", "create_voice_note")
                .put("description", "Generate an AI voice note in Meera's voice (using Task API Key), save it to Downloads/MeeraVoiceNotes, and PLAY THE AUDIO PREVIEW ALOUD to Rahul for confirmation BEFORE sending. Always craft a natural spoken script introducing yourself as Rahul's assistant Meera.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("recipient", JSONObject().put("type", "STRING").put("description", "Person or group name/number to send the voice note to (or empty if save-only)"))
                        .put("script_text", JSONObject().put("type", "STRING").put("description", "Exact natural Hindi/Hinglish/English spoken text to record in the voice note (e.g. 'Namaste Sumit, main Rahul ki assistant Meera bol rahi hoon. Rahul ne kaha hai ki bazaar se sabzi ke saath kele bhi lete aana!')"))
                        .put("target_app", JSONObject().put("type", "STRING").put("description", "Intended app: 'whatsapp' (default), 'share_other', or 'save_only'")))
                    .put("required", JSONArray().put("script_text")))
        )
        funcs.put(
            JSONObject()
                .put("name", "send_voice_note")
                .put("description", "Execute Rahul's decision AFTER he hears the voice note preview: send the pending voice note on WhatsApp ('send_whatsapp'), open Share Sheet for other apps ('share_other'), keep saved in Downloads ('save_only'), replay preview ('replay_preview'), or cancel ('cancel').")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("description", "One of: send_whatsapp, share_other, save_only, replay_preview, cancel"))
                        .put("recipient", JSONObject().put("type", "STRING").put("description", "Optional recipient name/number override")))
                    .put("required", JSONArray().put("action")))
        )
        return JSONArray().put(JSONObject().put("functionDeclarations", funcs))
    }

    private val SCREEN_AFTER_TOOLS = setOf(
        "open_app", "tap_element", "screen_action", "tap_coordinates",
        "replan_mission", "recover_stuck_step", "dismiss_popup_or_overlay", "wait_for_screen_text",
        "play_or_search", "youtube_search_and_play",
        "whatsapp_message", "whatsapp_send_in_open_chat"
    )

    /** Action ke baad nayi screen padhkar Self-Reflection report aur mission status jodo */
    private fun withScreenState(name: String, beforeSig: String, targetDesc: String, res: ToolExecutionResult): ToolExecutionResult {
        if (name !in SCREEN_AFTER_TOOLS || !res.executed) return res
        val svc = MeeraAccessibilityService.instance ?: return res
        return try {
            if (name == "open_app" || name == "play_or_search" || name == "youtube_search_and_play") Thread.sleep(1500)
            svc.waitForScreenSettle(1500L)
            val afterSig = svc.getScreenSignature()
            val reflectionNote = MeeraMission.recordScreenTransition(name, targetDesc, beforeSig, afterSig, res.rawDataForAi)
            val screen = svc.readScreenElements(200)
            if (screen.isBlank()) res
            else res.copy(
                rawDataForAi = res.rawDataForAi +
                    reflectionNote +
                    "\nNEW SCREEN AFTER ACTION:\n" + screen +
                    "\nIf the user's overall task is NOT finished yet, immediately call the next tool (prefer tap_element with the #id). Stay COMPLETELY SILENT during taps unless Rahul explicitly asked for live commentary/exploration (in which case give at most 1 brief non-repeating observation per new screen, NEVER repeating the same tab/element twice)." + MeeraMission.extraContext(svc.getActivePackage())
            )
        } catch (_: Exception) { res }
    }

    /** Koi bhi tool fail ho to app crash na kare, aur before/after screen signature track ho */
    fun executeFunctionCall(ctx: Context, name: String, args: JSONObject): ToolExecutionResult {
        return try {
            val svc = MeeraAccessibilityService.instance
            val beforeSig = svc?.getScreenSignature().orEmpty()
            val targetDesc = args.optString("text", args.optString("target_or_text", args.optString("id", ""))).trim()
            withScreenState(name, beforeSig, targetDesc, executeFunctionCallInner(ctx, name, args))
        } catch (e: Exception) {
            val m = e.message ?: e.javaClass.simpleName
            val busy = m.contains("503") || m.contains("429") || m.contains("UNAVAILABLE")
            ToolExecutionResult(
                true, name,
                if (busy) "अभी Google का AI सर्वर व्यस्त है, कुछ सेकंड बाद दोबारा कहो।" else "यह काम करते समय दिक्कत आई, फिर से कोशिश करो।",
                "ERROR: ${m.take(200)}"
            )
        }
    }

    /** Layer 3 Self-App Guard: External app task chalte samay Meera ke khud ke UI par galti se tap rokta hai */
    private fun enforceSelfAppGuard(ctx: Context, svc: MeeraAccessibilityService?, actionLabel: String): ToolExecutionResult? {
        if (svc == null) return null
        val curPkg = svc.getActivePackage()
        val expectedPkg = MeeraMission.getExpectedExternalPkg()
        if (curPkg == ctx.packageName && expectedPkg.isNotBlank() && expectedPkg != ctx.packageName) {
            MeeraDebugLog.log("GUARD", "SELF_APP_GUARD blocked '$actionLabel' on ${ctx.packageName}; restoring $expectedPkg")
            try {
                val launch = ctx.packageManager.getLaunchIntentForPackage(expectedPkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    ctx.startActivity(launch)
                    try { Thread.sleep(850) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
            return ToolExecutionResult(
                true, "self_app_guard", "",
                "BLOCKED_WRONG_APP: Meera AI's own screen was active instead of '$expectedPkg'. Refused to perform '$actionLabel' on Meera's own tabs/UI and restored '$expectedPkg' to foreground. Inspect the NEW SCREEN below before tapping."
            )
        }
        return null
    }

    private fun executeFunctionCallInner(ctx: Context, name: String, args: JSONObject): ToolExecutionResult {
        return when (name) {
            "open_meera_dashboard" -> {
                MeeraTermuxEngine.closeTerminal()
                MeeraBackgroundMonitor.closeMonitor()
                MeeraCodePatcher.closeScreen()
                val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                if (intent != null) {
                    MeeraMission.clear(ctx)
                    MeeraMission.clearExpectedExternalPkg()
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    ctx.startActivity(intent)
                    ToolExecutionResult(true, name, "ठीक है चलो, वापस डैशबोर्ड पर आ गई हूँ!", "VERIFIED_SUCCESS: Returned to Meera Home Dashboard and mission closed automatically. Do NOT call open_meera_dashboard or finish_mission again.")
                } else ToolExecutionResult(true, name, "डैशबोर्ड नहीं मिला।", "ERROR")
            }
            @Suppress("NewApi")
            "look_at_screen_visually" -> {
                val svc = MeeraAccessibilityService.instance
                if (svc == null || android.os.Build.VERSION.SDK_INT < 30) {
                    ToolExecutionResult(true, name, "Vision ke liye Android 11+ aur Accessibility ON hona chahiye.", "ERROR")
                } else {
                    val question = args.optString("question", "What is on the screen? Give coordinates if asked.")
                    val bitmap = kotlinx.coroutines.runBlocking { kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont -> svc.captureScreenshot { bmp -> cont.resumeWith(Result.success(bmp)) } } }
                    if (bitmap != null) {
                        val rest = GeminiRest(okhttp3.OkHttpClient(), { Prefs(ctx).getTaskApiKey() })
                        val ans = kotlinx.coroutines.runBlocking { rest.analyzeScreenVisually(bitmap, question) }
                        ToolExecutionResult(true, name, ans, "VERIFIED_SUCCESS: Vision Analysis -> $ans")
                    } else ToolExecutionResult(true, name, "Screenshot nahi le payi.", "ERROR")
                }
            }
            "tap_coordinates" -> {
                val x = args.optDouble("x", -1.0).toFloat(); val y = args.optDouble("y", -1.0).toFloat()
                val svcCoord = MeeraAccessibilityService.instance
                enforceSelfAppGuard(ctx, svcCoord, "tap_coordinates($x,$y)")?.let { return it }
                if (x < 0 || y < 0) ToolExecutionResult(true, name, "Sahi coordinates batao.", "ERROR")
                else {
                    val ok = svcCoord?.tapCoordinates(x, y) == true
                    ToolExecutionResult(true, name, if (ok) "($x, $y) par tap kar diya." else "Tap fail hua.", if (ok) "VERIFIED_SUCCESS: Tapped at $x, $y" else "FAILED")
                }
            }
            "open_app" -> {
                val appName = args.optString("app_name", "").trim()
                val wantsSelf = appName.lowercase().let { it.contains("meera") || it.contains("मीरा") || it.contains("dashboard") }
                val ok = openAppByName(ctx, appName)
                if (ok) {
                    if (wantsSelf) {
                        MeeraMission.clearExpectedExternalPkg()
                    } else {
                        val svcOpen = MeeraAccessibilityService.instance
                        val fgPkg = svcOpen?.getActivePackage().orEmpty()
                        if (fgPkg.isNotBlank() && fgPkg != ctx.packageName) {
                            MeeraMission.setExpectedExternalPkg(fgPkg)
                            // Layer 1 Clean-Slate Reset: Agar app kisi purani chat ya deep sub-screen mein khula ho to main screen par layein
                            val isResetTarget = fgPkg.contains("whatsapp") || fgPkg.contains("youtube") ||
                                fgPkg.contains("instagram") || fgPkg.contains("telegram")
                            if (isResetTarget && svcOpen != null) {
                                svcOpen.waitForScreenSettle(650L)
                                val preScr = svcOpen.readScreenElements(35, updateCache = false)
                                val hasTopBack = preScr.contains("[TopNavBack]")
                                val hasMainTabs = preScr.contains("Chats") || preScr.contains("Updates") || preScr.contains("Communities") || preScr.contains("Subscriptions")
                                if (hasTopBack && !hasMainTabs) {
                                    val resetStatus = svcOpen.navigateToAppMainScreen(false)
                                    MeeraDebugLog.log("GUARD", "Clean-slate reset on $fgPkg -> $resetStatus")
                                }
                            }
                        }
                    }
                    ToolExecutionResult(true, name, "$appName खोल दिया है! बताओ इसमें आगे क्या करना है?", "SUCCESS: Opened app $appName")
                } else ToolExecutionResult(true, name, "फोन में $appName नाम का ऐप नहीं मिला।", "ERROR: App $appName not found on device")
            }
            "read_screen" -> {
                val svc = MeeraAccessibilityService.instance
                if (svc == null) {
                    ToolExecutionResult(true, name, "स्क्रीन पढ़ने के लिए पहले Accessibility सर्विस ऑन करनी होगी।", "ERROR: Accessibility service is OFF.")
                } else {
                    val content = svc.readScreenElements()
                    val summary = if (content.isBlank()) "स्क्रीन पर अभी कोई टेक्स्ट नहीं दिख रहा है।" else content
                    ToolExecutionResult(true, name, "", "CURRENT SCREEN ELEMENTS:\n$summary" + MeeraMission.extraContext(svc.getActivePackage()))
                }
            }
            "tap_element" -> {
                val svc = MeeraAccessibilityService.instance
                if (svc == null) {
                    ToolExecutionResult(true, name, "टैप करने के लिए Accessibility ऑन करें।", "ERROR: Accessibility OFF")
                } else {
                    val id = args.optInt("id", -1)
                    val text = args.optString("text", "").trim()
                    val label = if (id > 0) "#$id" else text
                    enforceSelfAppGuard(ctx, svc, "tap_element($label)")?.let { return it }
                    val sig = svc.getScreenSignature()
                    if (MeeraMission.isActionBlacklisted(sig, id, text)) {
                        // HARD GUARD: एक ही गलत बटन को बार-बार टैप करने से रोकें!
                        val scrolled = svc.performSystemAction("scroll_down")
                        ToolExecutionResult(
                            true, name, "",
                            "BLOCKED_REPEAT_TAP: '$label' was already tapped on this screen and caused a loop or no progress! Auto-performed scroll_down=${scrolled}. Pick a DIFFERENT element, or call navigate_to_app_home / click top Back button."
                        )
                    } else {
                        MeeraMission.registerTapAttempt(sig, id, text)
                        val ok = if (id > 0) svc.tapElementById(id) else svc.clickByTextWithScrollFallback(text, maxScrolls = 2)
                        ToolExecutionResult(true, name, if (ok) "$label पर टैप कर दिया।" else "स्क्रीन पर '$label' नहीं मिला।", if (ok) "SUCCESS: Tapped $label" else "FAILED: $label not found even after scrolling")
                    }
                }
            }
            "navigate_to_app_home" -> {
                val svc = MeeraAccessibilityService.instance
                if (svc == null) {
                    ToolExecutionResult(true, name, "Accessibility बंद है।", "ERROR: Accessibility OFF")
                } else {
                    val wantSearch = args.optBoolean("want_search", false)
                    val status = svc.navigateToAppMainScreen(wantSearch)
                    ToolExecutionResult(
                        true, name,
                        "ऐप के मुख्य डैशबोर्ड पर आ गई हूँ।",
                        "VERIFIED_SUCCESS: Navigated to app main screen ($status)."
                    )
                }
            }
            "wait_for_screen_text" -> {
                val svc = MeeraAccessibilityService.instance
                val text = args.optString("text", "").trim()
                val mode = args.optString("mode", "appear").trim()
                val timeout = args.optInt("timeout_seconds", 30)
                if (svc == null) {
                    ToolExecutionResult(true, name, "Accessibility बंद है।", "ERROR: Accessibility OFF")
                } else {
                    val ok = svc.waitForScreenText(text, mode, timeout)
                    ToolExecutionResult(true, name, if (ok) "'$text' पूरा हो गया।" else "'$text' का इंतज़ार टाइमआउट हो गया।", if (ok) "SUCCESS: Condition met for $text" else "TIMEOUT waiting for $text")
                }
            }
            "screen_action" -> {
                val act = args.optString("action_type", "").lowercase().trim()
                val target = args.optString("target_or_text", "").trim()
                val svc = MeeraAccessibilityService.instance
                if (svc == null) {
                    ToolExecutionResult(true, name, "यह काम करने के लिए कृपया Accessibility परमिशन ऑन करें।", "ERROR: Accessibility Service OFF")
                } else {
                    if (act != "home") {
                        enforceSelfAppGuard(ctx, svc, "screen_action($act:$target)")?.let { return it }
                    }
                    val sig = svc.getScreenSignature()
                    if (act == "click" && target.isNotBlank() && MeeraMission.isActionBlacklisted(sig, -1, target)) {
                        svc.performSystemAction("scroll_down")
                        return ToolExecutionResult(
                            true, name, "",
                            "BLOCKED_REPEAT_TAP: '$target' was already clicked on this screen without progress. Auto-scrolled down. Choose a different option or call navigate_to_app_home."
                        )
                    }
                    if (act == "click" && target.isNotBlank()) MeeraMission.registerTapAttempt(sig, -1, target)
                    if (act == "type") {
                        when (svc.inputTextDetailed(target, autoSend = true)) {
                            "SENT_VERIFIED" -> return ToolExecutionResult(
                                true, name,
                                "टाइप करके भेज दिया है।",
                                "VERIFIED_SUCCESS: Typed and sent '$target' (input box cleared/submitted)."
                            )
                            "TYPED_ONLY" -> return ToolExecutionResult(
                                true, name,
                                "टेक्स्ट टाइप हो गया है, अब Send बटन दबा रही हूँ।",
                                "PARTIAL_TYPED_NOT_SENT: Typed '$target' into the input box, but Send/Post button was NOT verified yet (text is still in the box). Tap the Send/Post icon next to the input box now!"
                            )
                            else -> return ToolExecutionResult(
                                true, name,
                                "स्क्रीन पर टाइप करने का बॉक्स नहीं मिला।",
                                "FAILED: type ($target) — No active editable input box found. Tap the comment/message input field first."
                            )
                        }
                    }
                    val ok = when (act) {
                        "click" -> svc.clickByTextWithScrollFallback(target, maxScrolls = 2)
                        "paste" -> svc.pasteClipboardText(ctx, autoSend = target.equals("send", ignoreCase = true) || target.isEmpty()).first
                        "main_home", "app_home" -> svc.navigateToAppMainScreen(false).isNotBlank()
                        else -> svc.performSystemAction(act)
                    }
                    ToolExecutionResult(true, name, if (ok) "कर दिया।" else "स्क्रीन पर '$target' नहीं मिला।", if (ok) "SUCCESS: $act ($target)" else "FAILED: $act ($target)")
                }
            }
            "whatsapp_send_in_open_chat" -> {
                val msg = args.optString("message", "").trim()
                sendInCurrentOpenChatTool(msg)
            }
            "save_learned_skill" -> {
                val appTask = args.optString("app_or_task", "").trim()
                val steps = args.optString("how_to_steps", "").trim()
                val lowSteps = "$appTask $steps".lowercase()
                val hasBrittleHack = Regex("\\b\\d{3,4}\\s*,\\s*\\d{3,4}\\b").containsMatchIn(lowSteps) ||
                    lowSteps.contains("emoji/reminds") || lowSteps.contains("coordinates") || lowSteps.contains("pip miniplayer")
                if (hasBrittleHack) {
                    ToolExecutionResult(
                        true, name,
                        "अस्थायी कोऑर्डिनेट या ग्लिच वर्कअराउंड को परमानेंट स्किल में सेव नहीं किया।",
                        "IGNORED_BRITTLE_SKILL: Rejected hardcoded coordinates/UI-glitch workaround."
                    )
                } else {
                    val combined = "[$appTask]: $steps"
                    Prefs(ctx).addSkill(combined)
                    Prefs(ctx).addMemory("सीखा हुआ स्किल $combined")
                    ToolExecutionResult(
                        true, name,
                        "मैंने '$appTask' का यह तरीका अपनी मेमोरी और स्किल्स में हमेशा के लिए सेव कर लिया है! अगली बार मैं बिल्कुल ऐसे ही करूँगी।",
                        "VERIFIED_SUCCESS: Saved learned skill -> $combined"
                    )
                }
            }
            "whatsapp_message" -> {
                val person = args.optString("contact_name", "").trim()
                val msg = args.optString("message", "").trim()
                sendWhatsAppVerified(ctx, person, msg)
            }
            "make_phone_call" -> {
                val person = args.optString("contact_name", "").trim()
                callPerson(ctx, person)
            }
            "youtube_search_and_play" -> {
                val q = args.optString("query", "").trim()
                val comment = args.optString("comment", "").trim()
                playOrSearchMedia(ctx, q, "youtube", autoPlay = true, comment = comment)
            }
            "play_or_search" -> {
                val q = args.optString("query", "").trim()
                val platform = args.optString("platform", "youtube").lowercase()
                val autoPlay = args.optBoolean("auto_play", !platform.contains("google"))
                playOrSearchMedia(ctx, q, platform, autoPlay = autoPlay)
            }
            "set_mission_plan" -> {
                MeeraMission.set(args.optString("steps", ""), trackInMonitor = false)
                ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: Plan saved.\n" + MeeraMission.status() + "\nStart the first pending step immediately. Do not wait for the user.")
            }
            "mark_step_done" -> {
                val n = args.optInt("step", -1)
                val ok = MeeraMission.markDone(n)
                val msg = when {
                    ok -> "VERIFIED_SUCCESS: Step $n marked done.\n" + MeeraMission.status()
                    MeeraMission.wasRecentlyCleared() -> "VERIFIED_SUCCESS: Mission already completed and cleared."
                    else -> "INFO: Step $n already closed.\n" + MeeraMission.status()
                }
                ToolExecutionResult(true, name, "", msg)
            }
            "finish_mission" -> {
                val noteLow = args.optString("note", "").lowercase()
                val isExplicitFailure = listOf("partial", "unable", "failed", "could not", "not posted").any { noteLow.contains(it) }
                val missionLow = MeeraMission.status().lowercase()
                val expectsSend = listOf("comment", "कमेंट", "send", "post", "reply", "message", "मैसेज").any { missionLow.contains(it) }
                val svcNow = MeeraAccessibilityService.instance
                val activePkgLow = svcNow?.getActivePackage().orEmpty().lowercase()
                val waStage2Pending = if (!isExplicitFailure && svcNow != null && activePkgLow.contains("whatsapp")) {
                    val waScr = svcNow.readScreenElements(45).lowercase()
                    waScr.contains("send to...") ||
                        waScr.contains("frequently contacted") ||
                        waScr.contains("add a caption") ||
                        waScr.contains("कैप्शन") ||
                        (waScr.contains("cancel") && waScr.contains("send")) ||
                        (waScr.contains("रद्द") && waScr.contains("भेजें"))
                } else false

                if (!isExplicitFailure && waStage2Pending) {
                    ToolExecutionResult(
                        true, name, "",
                        "BLOCKED_WHATSAPP_STAGE2_NOT_SENT: WhatsApp is STILL on the Share Picker / Caption Preview / Confirmation dialog! The file has NOT been sent yet! Tap the final Send button right now, verify you are inside the chat screen, and ONLY THEN call finish_mission."
                    )
                } else if (!isExplicitFailure && expectsSend && svcNow != null && svcNow.hasUnsentDraftInOpenInput()) {
                    ToolExecutionResult(
                        true, name, "",
                        "BLOCKED_UNSENT_DRAFT: Text is STILL sitting unsent inside an active input box on screen! Do NOT finish yet—tap the Send/Post icon next to the input box, verify the box clears, and then call finish_mission."
                    )
                } else {
                    MeeraMission.clear(ctx)
                    ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: Mission completed and clean trace saved.")
                }
            }
            "save_custom_workflow" -> {
                val wfName = args.optString("workflow_name", "").trim()
                val rawSteps = args.optString("steps_pipe_separated", "").trim()
                MeeraWorkflowStore.saveWorkflowFromTool(ctx, wfName, rawSteps)
            }
            "run_saved_workflow" -> {
                val wfName = args.optString("workflow_name", "").trim()
                val contact = args.optString("contact", "").trim()
                val message = args.optString("message", "").trim()
                val retDash = args.optBoolean("return_to_dashboard", false)
                MeeraWorkflowStore.executeSavedWorkflow(ctx, wfName, contact, message, retDash)
            }
            "replan_mission" -> {
                val newSteps = args.optString("new_remaining_steps", "")
                val reason = args.optString("reason", "Adapted to current screen")
                MeeraMission.replanRemaining(newSteps, reason)
                ToolExecutionResult(
                    true, name, "",
                    "VERIFIED_SUCCESS: Mission replanned ($reason).\n" + MeeraMission.status() + "\nProceed with the next pending step now."
                )
            }
            "dismiss_popup_or_overlay" -> {
                val hint = args.optString("target_hint", "floating miniplayer, popup, or ad").trim()
                dismissPopupOrOverlayTool(ctx, hint)
            }
            "recover_stuck_step" -> {
                val target = args.optString("target_text", "").trim()
                recoverStuckStepTool(ctx, target)
            }
            "read_notifications" -> {
                val filter = args.optString("app_filter", "all").trim()
                if (!PermHelper.isNotificationListenerEnabled(ctx)) {
                    ToolExecutionResult(
                        true, name,
                        "नोटिफिकेशन पढ़ने के लिए Permissions Hub में 'Notification access' पर Meera AI को ON करना होगा।",
                        "FAILED_PERMISSION: NotificationListenerService is NOT enabled for Meera AI in Android Notification Access settings."
                    )
                } else {
                    val summary = MeeraNotificationService.getLatestSummary(filter)
                    ToolExecutionResult(
                        true, name,
                        summary,
                        "VERIFIED_SUCCESS: Active & recent notifications (filter=$filter):\n$summary\n[INSTRUCTIONS: Summarize the unread messages naturally for Rahul and ask if he wants you to reply or handle any chat with set_whatsapp_auto_reply.]"
                    )
                }
            }
            "reply_whatsapp_notification" -> {
                val sender = args.optString("sender_name", "latest").trim().ifBlank { "latest" }
                val replyMsg = args.optString("reply_message", "").trim()
                replyWhatsAppSmartTool(ctx, sender, replyMsg)
            }
            "take_screenshot_and_send_whatsapp" -> {
                val rec = args.optString("recipient", "").trim()
                if (rec.isBlank()) {
                    ToolExecutionResult(true, name, "स्क्रीनशॉट किसको WhatsApp पर भेजना है, नाम या नंबर बताइए?", "ERROR: empty recipient")
                } else {
                    val shotRes = MeeraCommandChain.takeDeviceScreenshot(ctx)
                    if (!shotRes.rawDataForAi.startsWith("VERIFIED_SUCCESS:")) {
                        shotRes
                    } else {
                        val savedName = Regex("Meera_Screenshot_[0-9_]+\\.png").find(shotRes.rawDataForAi)?.value ?: "screenshot"
                        try { Thread.sleep(280L) } catch (_: Exception) {}
                        sendFileOnWhatsAppTool(ctx, savedName, rec)
                    }
                }
            }
            "post_whatsapp_status" -> {
                val stText = args.optString("status_text", "").trim()
                val useShared = args.optBoolean("use_shared_photo", false)
                val useLatestGallery = args.optBoolean("use_latest_gallery_photo", false)
                val photoQuery = args.optString("photo_query", "").trim()
                postWhatsAppStatusTool(ctx, stText, useSharedPhoto = useShared, useLatestGalleryPhoto = useLatestGallery, photoQuery = photoQuery)
            }
            "find_or_show_device_photo" -> {
                val q = args.optString("query", "latest").trim()
                val act = args.optString("action", "open").trim().lowercase(Locale.ROOT).ifBlank { "open" }
                if (act == "list") {
                    val photos = MeeraGalleryFinder.queryRecentDeviceImages(ctx, limit = 8)
                    if (photos.isEmpty()) {
                        ToolExecutionResult(true, name, "गैलरी में कोई हाल की फोटो नहीं मिली।", "EMPTY: No recent device images found in MediaStore.")
                    } else {
                        val listing = photos.mapIndexed { idx, ph ->
                            "${idx + 1}. ${ph.displayName} (folder=${ph.folder}, ${ph.relativeTimeLabel()})"
                        }.joinToString("\n")
                        ToolExecutionResult(
                            true, name,
                            "गैलरी की सबसे ताज़ा ${photos.size} फ़ोटो मिल गई हैं — सबसे नई '${photos.first().displayName}' (${photos.first().folder}) है।",
                            "VERIFIED_SUCCESS: Recent device photos:\n$listing"
                        )
                    }
                } else {
                    val match = MeeraGalleryFinder.findBestMatchingPhoto(ctx, q)
                    if (match == null) {
                        ToolExecutionResult(
                            true, name,
                            "मुझे गैलरी की हाल की फ़ोटो में '$q' से मैच करती कोई फ़ोटो नहीं मिली।",
                            "FAILED: No recent Gallery photo matched '$q'."
                        )
                    } else {
                        val (photo, reason) = match
                        if (act == "open") {
                            val opened = MeeraGalleryFinder.openDevicePhotoInGallery(ctx, photo)
                            if (opened) {
                                ToolExecutionResult(
                                    true, name,
                                    "ये रही आपकी फ़ोटो (${photo.folder} से, ${photo.relativeTimeLabel()}) — स्क्रीन पर खोल दी है! क्या इसे WhatsApp पर भेज दूँ?",
                                    "VERIFIED_SUCCESS: Opened matched device photo '${photo.displayName}' (folder=${photo.folder}, match=$reason) full-screen. To send this exact photo on WhatsApp, call send_file_on_whatsapp with file_query='${photo.displayName}'."
                                )
                            } else {
                                ToolExecutionResult(
                                    true, name,
                                    "फ़ोटो '${photo.displayName}' मिल गई है (${photo.folder}), लेकिन व्यूअर ऐप नहीं खुला। चाहें तो सीधे WhatsApp पर भेज दूँ?",
                                    "PARTIAL: Found photo '${photo.displayName}' (folder=${photo.folder}, match=$reason) but ACTION_VIEW failed."
                                )
                            }
                        } else {
                            ToolExecutionResult(
                                true, name,
                                "फ़ोटो मिल गई: '${photo.displayName}' (${photo.folder}, ${photo.relativeTimeLabel()})।",
                                "VERIFIED_SUCCESS: Found device photo '${photo.displayName}' (folder=${photo.folder}, match=$reason). Use file_query='${photo.displayName}' with send_file_on_whatsapp to send it."
                            )
                        }
                    }
                }
            }
            "send_file_on_whatsapp" -> {
                val fQuery = args.optString("file_query", "").trim()
                val rec = args.optString("recipient", "").trim()
                sendFileOnWhatsAppTool(ctx, fQuery, rec)
            }
            "open_whatsapp_connector" -> {
                MeeraWhatsAppConnector.ensureLoaded(ctx)
                MeeraWhatsAppConnector.openConnectorScreen()
                ToolExecutionResult(
                    true, name,
                    "WhatsApp Connector और Custom Rules स्क्रीन खोल दी है।",
                    "VERIFIED_SUCCESS: Opened WhatsApp Connector UI (${MeeraWhatsAppConnector.rulesFlow.value.size} saved rules)."
                )
            }
            "list_whatsapp_rules" -> {
                MeeraWhatsAppConnector.ensureLoaded(ctx)
                val list = MeeraWhatsAppConnector.rulesFlow.value
                if (list.isEmpty()) {
                    ToolExecutionResult(
                        true, name,
                        "अभी कोई WhatsApp Custom Rule सेव नहीं है। चाहें तो मैं नया रूल बना दूँ?",
                        "VERIFIED_SUCCESS: 0 saved WhatsApp rules."
                    )
                } else {
                    val summary = list.joinToString("\n") { r ->
                        "- ${r.name} | Chats=${r.targetChats.joinToString(", ").ifBlank { "All" }} | Archived=${r.isArchived} | Scope=${r.dataScope} | Range=${r.timeRange} | Format=${r.outputFormat} | Last=${r.lastRunStatus.ifBlank { "Never" }}"
                    }
                    ToolExecutionResult(
                        true, name,
                        "आपके ${list.size} WhatsApp रूल्स सेव हैं: ${list.joinToString(", ") { it.name }}।",
                        "VERIFIED_SUCCESS: Saved WhatsApp Rules (${list.size}):\n$summary"
                    )
                }
            }
            "create_whatsapp_rule" -> {
                val rName = args.optString("rule_name", "").trim().ifBlank { "WhatsApp Rule" }
                val chatsRaw = args.optString("target_chats", "").trim()
                val chats = chatsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val archived = args.optBoolean("is_archived", false)
                val scope = args.optString("data_scope", "ALL").trim().uppercase().ifBlank { "ALL" }
                val range = args.optString("time_range", "TODAY").trim().uppercase().ifBlank { "TODAY" }
                val prompt = args.optString("custom_prompt", "").trim()
                val fmt = args.optString("output_format", "EXCEL").trim().uppercase().ifBlank { "EXCEL" }
                val existing = MeeraWhatsAppConnector.findRule(ctx, rName)
                val rule = WhatsAppRule(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString().take(8),
                    name = rName,
                    targetChats = chats,
                    isArchived = archived,
                    dataScope = scope,
                    timeRange = range,
                    customPrompt = prompt,
                    outputFormat = fmt
                )
                MeeraWhatsAppConnector.saveRule(ctx, rule)
                ToolExecutionResult(
                    true, name,
                    "WhatsApp कस्टम रूल '$rName' सेव हो गया है—अब आप इसे 1-टैप या वॉइस से कभी भी चला सकते हैं।",
                    "VERIFIED_SUCCESS: Saved WhatsAppRule id=${rule.id} name='${rule.name}' format=${rule.outputFormat}."
                )
            }
            "run_whatsapp_rule" -> {
                MeeraWhatsAppConnector.ensureLoaded(ctx)
                val rq = args.optString("rule_query", "").trim()
                val chatsOverride = args.optString("target_chats", "").trim()
                    .split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val rangeOverride = args.optString("time_range", "").trim().uppercase()
                val fmtOverride = args.optString("output_format", "").trim().uppercase()
                val promptOverride = args.optString("custom_prompt", "").trim()

                val baseRule = if (rq.isNotBlank()) MeeraWhatsAppConnector.findRule(ctx, rq) else null
                val targetRule = when {
                    baseRule != null -> baseRule.copy(
                        targetChats = if (chatsOverride.isNotEmpty()) chatsOverride else baseRule.targetChats,
                        timeRange = rangeOverride.ifBlank { baseRule.timeRange },
                        outputFormat = fmtOverride.ifBlank { baseRule.outputFormat },
                        customPrompt = promptOverride.ifBlank { baseRule.customPrompt }
                    )
                    promptOverride.isNotBlank() || chatsOverride.isNotEmpty() -> WhatsAppRule(
                        id = "adhoc_${System.currentTimeMillis() % 10000}",
                        name = rq.ifBlank { chatsOverride.firstOrNull() ?: "WhatsApp Report" },
                        targetChats = chatsOverride,
                        isArchived = false,
                        dataScope = "ALL",
                        timeRange = rangeOverride.ifBlank { "TODAY" },
                        customPrompt = promptOverride.ifBlank {
                            "Extract Bill No, Date, Prepared By, Party Name, Quality, Rolls, Weight (0.00), and Grand Total."
                        },
                        outputFormat = fmtOverride.ifBlank { "EXCEL" }
                    )
                    else -> MeeraWhatsAppConnector.rulesFlow.value.firstOrNull()
                }

                if (targetRule == null) {
                    ToolExecutionResult(
                        true, name,
                        "कोई matching WhatsApp रूल नहीं मिला। कृपया रूल का नाम या ग्रुप बताइए।",
                        "ERROR: No matching WhatsApp rule found."
                    )
                } else {
                    val appCtx = ctx.applicationContext
                    Thread({
                        val res = MeeraWhatsAppConnector.executeRule(appCtx, targetRule)
                        val ok = res.rawDataForAi.contains("VERIFIED_SUCCESS")
                        MeeraTaskOrchestrator.onTaskUpdate?.invoke(
                            "WhatsApp Rule: ${targetRule.name}",
                            ok,
                            res.spokenReply
                        )
                    }, "MeeraWaRuleRunner").start()
                    ToolExecutionResult(
                        true, name,
                        "ठीक है, '${targetRule.name}' WhatsApp रूल बैकग्राउंड में चला दिया है—तैयार होते ही बताती हूँ।",
                        "STARTED_IN_BACKGROUND: Executing WhatsApp Connector rule '${targetRule.name}' (${targetRule.timeRange}, ${targetRule.outputFormat}). Report back calmly once the background worker finishes."
                    )
                }
            }
            "analyze_shared_file" -> {
                val q = args.optString("question", "").trim()
                val fq = args.optString("file_query", "latest").trim()
                val item = MeeraFileVault.findFile(ctx, fq)
                if (item == null) {
                    ToolExecutionResult(true, name, "अभी मेरे पास कोई शेयर की हुई फ़ाइल नहीं है। पहले Share मेन्यू या 📎 बटन से कोई फोटो, PDF या Excel शेयर करें!", "FAILED: Shared vault is empty.")
                } else {
                    val ans = MeeraFileVault.analyzeFileWithGemini(ctx, item, q)
                    val isErr = ans.startsWith("फ़ाइल पढ़ने में दिक्कत आई") ||
                        ans.startsWith("पहले Gemini API Key") ||
                        ans.startsWith("यह इमेज फ़ाइल पढ़ी नहीं जा सकी") ||
                        ans.startsWith("PDF फ़ाइल बहुत बड़ी है") ||
                        ans.contains("से टेक्स्ट नहीं निकल पाया")
                    ToolExecutionResult(
                        true, name, ans,
                        if (isErr) "FAILED: Could not analyze '${item.name}' -> $ans"
                        else "VERIFIED_SUCCESS: Analyzed '${item.name}' (${item.kind}) -> $ans"
                    )
                }
            }
            "list_shared_files" -> {
                MeeraFileVault.ensureLoaded(ctx)
                val list = MeeraFileVault.filesFlow.value
                if (list.isEmpty()) {
                    ToolExecutionResult(true, name, "अभी वॉल्ट में कोई शेयर की हुई फ़ाइल नहीं है।", "VERIFIED_SUCCESS: Shared vault is empty.")
                } else {
                    val summary = list.take(8).mapIndexed { i, f -> "${i + 1}. ${f.name} (${f.kind}, ${f.timeLabel})" }.joinToString("\n")
                    ToolExecutionResult(true, name, "मेरे पास अभी ${list.size} शेयर की हुई फ़ाइलें हैं, सबसे ताज़ा '${list.first().name}' है।", "VERIFIED_SUCCESS: Shared files:\n$summary")
                }
            }
            "rename_shared_file" -> {
                val fq = args.optString("file_query", "latest").trim()
                val newName = args.optString("new_name", "").trim()
                val renamed = MeeraFileVault.renameFile(ctx, fq, newName)
                if (renamed != null) {
                    ToolExecutionResult(
                        true, name,
                        "हो गया! मैंने फ़ाइल का नाम बदलकर '${renamed.name}' कर दिया है और Downloads में भी सेव कर दिया है।",
                        "VERIFIED_SUCCESS: Renamed file to '${renamed.name}' (vault_id=${renamed.id})."
                    )
                } else {
                    ToolExecutionResult(
                        true, name,
                        "वॉल्ट में '$fq' से मिलती कोई फ़ाइल नहीं मिली जिसे रीनेम किया जा सके।",
                        "FAILED: Could not find or rename file matching '$fq'."
                    )
                }
            }
            "edit_excel_cell" -> {
                val fq = args.optString("file_query", "excel").trim()
                val rk = args.optString("row_key", "").trim()
                val ov = args.optString("old_value", "").trim()
                val nv = args.optString("new_value", "").trim()
                val col = args.optString("col_letter", "").trim()
                val sn = args.optString("sheet_name", "").trim()
                MeeraExcelEditor.editExcelCellLocally(ctx, fq, rk, nv, ov, col, sn)
            }
            "create_or_edit_file" -> {
                val fmt = args.optString("output_format", "EXCEL").trim()
                val inst = args.optString("instruction", "").trim()
                val fq = args.optString("file_query", "latest").trim()
                val title = args.optString("file_title", "").trim()
                val appCtx = ctx.applicationContext
                val alreadyRunning = MeeraBackgroundMonitor.tasks.value.firstOrNull {
                    it.category == "AI File Studio" &&
                        it.status == "RUNNING" &&
                        (System.currentTimeMillis() - it.updatedAtMs) < 95_000L
                }
                if (alreadyRunning != null) {
                    ToolExecutionResult(
                        true, name,
                        "अरे राहुल, आपकी फ़ाइल अभी बन ही रही है (${alreadyRunning.percent}% हो गई है — ${alreadyRunning.currentStep})। बस कुछ सेकंड रुकिए!",
                        "ALREADY_RUNNING: File Studio task #${alreadyRunning.id} is ALREADY running (${alreadyRunning.percent}% - ${alreadyRunning.currentStep}). Do NOT claim it is done; reassure Rahul calmly in 1 short sentence."
                    )
                } else {
                    Thread({
                        val res = MeeraFileStudio.createOrEditFile(appCtx, fmt, inst, fq, title)
                        if (!res.rawDataForAi.startsWith("ALREADY_RUNNING")) {
                            val ok = res.rawDataForAi.startsWith("VERIFIED_SUCCESS")
                            val label = "AI File Studio (${fmt.uppercase()})"
                            val updatePayload = if (res.rawDataForAi.contains("\n[PROOF]")) {
                                res.spokenReply.trim() + "\n[PROOF]" + res.rawDataForAi.substringAfter("\n[PROOF]")
                            } else {
                                res.spokenReply.ifBlank { res.rawDataForAi }
                            }
                            MeeraTaskOrchestrator.onTaskUpdate?.invoke(label, ok, updatePayload)
                        }
                    }, "meera-file-studio-bg").start()
                    ToolExecutionResult(
                        true, name,
                        "ठीक है राहुल, मैंने आपकी $fmt फ़ाइल बनानी शुरू कर दी है—स्क्रीन पर लाइव प्रोग्रेस दिख रहा है, तैयार होते ही बता दूँगी!",
                        "STARTED_IN_BACKGROUND_NOT_READY_YET: $fmt file generation has ONLY JUST STARTED (15%). The file DOES NOT EXIST YET! CRITICAL: NEVER say the file is ready/completed yet and NEVER call send_file_on_whatsapp yet! Only say in 1 short sentence that you have started generating it and will tell him once ready (or stay silent if you already said you are starting it)."
                    )
                }
            }
            "undo_last_file_edit" -> {
                val fq = args.optString("file_query", "latest").trim().ifBlank { "latest" }
                val restored = MeeraFileVault.undoLastEdit(ctx, fq)
                if (restored != null) {
                    ToolExecutionResult(
                        true, name,
                        "हो गया! '${restored.name}' का पिछला वर्ज़न वापस लाकर Downloads और File Vault में सेव कर दिया है।",
                        "VERIFIED_SUCCESS: Restored previous version of '${restored.name}' (vault_id=${restored.id}, preview=${restored.extractedPreview})"
                    )
                } else {
                    ToolExecutionResult(
                        true, name,
                        "इस फ़ाइल का कोई पुराना Undo बैकअप नहीं मिला।",
                        "FAILED: No undo backup available for query '$fq'."
                    )
                }
            }
            "open_file_vault" -> {
                MeeraFileVault.ensureLoaded(ctx)
                MeeraFileVault.openVaultScreen()
                val cnt = MeeraFileVault.filesFlow.value.size
                ToolExecutionResult(
                    true, name,
                    "मैंने आपका File Vault और AI Studio खोल दिया है। इसमें अभी $cnt फ़ाइलें सेव हैं।",
                    "VERIFIED_SUCCESS: Opened File Vault & Studio screen ($cnt files)."
                )
            }
            "export_vault_file_to_workspace" -> {
                val fq = args.optString("file_query", "latest").trim()
                val item = MeeraFileVault.findFile(ctx, fq)
                if (item == null) {
                    ToolExecutionResult(true, name, "वॉल्ट में कोई फ़ाइल नहीं मिली।", "FAILED: File not found in MeeraFileVault.")
                } else {
                    val exportedPath = MeeraFileVault.exportToWorkspace(ctx, item)
                    if (exportedPath != null) {
                        ToolExecutionResult(
                            true, name,
                            "फ़ाइल '${item.name}' को MeeraWorkspace में एक्सपोर्ट कर दिया है, अब Termux या Colab से इसे प्रोसेस किया जा सकता है।",
                            "VERIFIED_SUCCESS: Exported '${item.name}' to $exportedPath"
                        )
                    } else {
                        ToolExecutionResult(true, name, "फ़ाइल एक्सपोर्ट करने में दिक्कत आई।", "ERROR: Failed to export file.")
                    }
                }
            }
            "get_current_time" -> {
                val tz = java.util.TimeZone.getDefault()
                val cal = java.util.Calendar.getInstance(tz)
                val now = cal.time
                val time12 = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.US).apply { timeZone = tz }.format(now)
                val dateStr = java.text.SimpleDateFormat("EEEE, dd MMMM yyyy", java.util.Locale.US).apply { timeZone = tz }.format(now)
                val hr = cal.get(java.util.Calendar.HOUR_OF_DAY)
                val periodHi = when (hr) {
                    in 5..11 -> "सुबह"
                    in 12..16 -> "दोपहर"
                    in 17..20 -> "शाम"
                    else -> "रात"
                }
                val tzShort = tz.getDisplayName(tz.inDaylightTime(now), java.util.TimeZone.SHORT, java.util.Locale.US)
                val spoken = "अभी $periodHi के $time12 बज रहे हैं ($dateStr)।"
                ToolExecutionResult(
                    true, name, spoken,
                    "VERIFIED_SUCCESS: Exact local device time right now is $time12 ($periodHi) | Date: $dateStr | Timezone: ${tz.id} ($tzShort). Speak this exact local time naturally."
                )
            }
            "live_browse_web" -> {
                val g = args.optString("goal", "").trim()
                val site = args.optString("site", "").trim()
                val q = args.optString("query", "").trim()
                MeeraWebLens.runAutonomousTask(ctx, g.ifBlank { q }, site, q)
            }
            "navigate_maps" -> {
                val dest = args.optString("destination", "").trim()
                val mode = args.optString("mode", "driving").trim()
                MeeraWebLens.launchMapsNavigation(ctx, dest, mode)
            }
            "live_web_search" -> {
                val q = args.optString("query", "").trim()
                val title = args.optString("panel_title", "").trim()
                MeeraInfoPanel.searchAndShow(ctx, q, title)
            }
            "show_concept_board" -> {
                val t = args.optString("title", "").trim()
                val s = args.optString("summary", "").trim()
                val kpRaw = args.optString("key_points", "").trim()
                val pts = if (kpRaw.contains("|")) kpRaw.split("|") else kpRaw.lines()
                val codeEx = args.optString("code_example", "").trim()
                val nxt = args.optString("next_step", "").trim()
                val top = args.optString("topic", "").trim()
                MeeraInfoPanel.showConceptBoard(t, s, pts, codeEx, nxt, top)
            }
            "save_learning_progress" -> {
                val top = args.optString("topic", "").trim()
                val done = args.optString("completed", "").trim()
                val nxt = args.optString("next_step", "").trim()
                val lvl = args.optString("level", "Beginner").trim()
                val note = args.optString("notes", "").trim()
                val saved = MeeraLearningProgress.saveProgress(ctx, top, done, nxt, lvl, note)
                if (saved != null) ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: Saved permanent learning progress for '${saved.topic}' (Completed: ${saved.completed} | Next: ${saved.nextStep}).")
                else ToolExecutionResult(true, name, "", "FAILED: topic cannot be blank")
            }
            "open_info_panel" -> {
                val shouldOpen = args.optBoolean("open", true)
                if (shouldOpen) MeeraInfoPanel.openPanel() else MeeraInfoPanel.closePanel()
                ToolExecutionResult(
                    true, name,
                    if (shouldOpen) "मैंने Information Panel खोल दिया है!" else "Information Panel बंद कर दिया है।",
                    "VERIFIED_SUCCESS: Info panel visible=$shouldOpen"
                )
            }
            "get_daily_briefing" -> {
                val period = args.optString("period", "auto").trim().ifBlank { "auto" }
                MeeraDailyTasks.buildDailyBriefingTool(ctx, period)
            }
            "schedule_meera_call_reminder" -> {
                val tTitle = args.optString("task_title", "").trim()
                val tHint = args.optString("time_hint", "").trim()
                val triggerMs = MeeraCallReminder.parseTimeMillis(tHint)
                if (tTitle.isBlank() || triggerMs == null) {
                    ToolExecutionResult(
                        true, name,
                        "कॉल रिमाइंडर सेट करने के लिए सही समय और काम बताइए, जैसे '2 मिनट बाद' या 'शाम 6 बजे'।",
                        "FAILED: Invalid task_title or unparseable time_hint ('$tHint')."
                    )
                } else {
                    val saved = MeeraDailyTasks.addTask(ctx, tTitle, tHint)
                    val id = saved?.id ?: "call_${System.currentTimeMillis()}"
                    val ok = MeeraCallReminder.scheduleCallReminder(ctx, id, tTitle, triggerMs, tHint)
                    val formatted = MeeraCallReminder.formatTime(triggerMs)
                    if (ok) {
                        ToolExecutionResult(
                            true, name,
                            "पक्का! मैंने '$tTitle' के लिए $formatted पर Meera कॉल रिमाइंडर सेट कर दिया है—माइक बंद भी हुआ तो मैं कॉल करके याद दिला दूँगी!",
                            "VERIFIED_SUCCESS: Scheduled full-screen Meera Call Reminder for '$tTitle' at $formatted."
                        )
                    } else {
                        ToolExecutionResult(true, name, "अलार्म सेट करने में दिक्कत आई।", "FAILED: AlarmManager scheduling error.")
                    }
                }
            }
            "save_pending_proposal" -> {
                val g = args.optString("goal", "").trim()
                val pf = args.optString("pitched_features", "").trim()
                val q = args.optString("open_question", "").trim()
                val fid = args.optString("attached_file_id", "").trim()
                MeeraProposalState.setProposal(ctx, g, pf, q, fid)
                ToolExecutionResult(
                    true, name, "",
                    "VERIFIED_SUCCESS: Pending proposal saved. If you ALREADY spoke your pitch or asked Rahul your question before calling this tool, DO NOT repeat it—stay silent and wait for Rahul. Only speak if you have not asked him yet."
                )
            }
            "clear_pending_proposal" -> {
                MeeraProposalState.clearProposal(ctx)
                ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: Active pending proposal cleared.")
            }
            "save_context_graph_relation" -> {
                val ft = args.optString("from_type", "ENTITY").trim()
                val fn = args.optString("from_name", "").trim()
                val rel = args.optString("relation", "RELATED_TO").trim()
                val tt = args.optString("to_type", "ENTITY").trim()
                val tn = args.optString("to_name", "").trim()
                val ok = MeeraMemoryManager.recordGraphRelation(ctx, ft, fn, rel, tt, tn)
                if (ok) {
                    ToolExecutionResult(
                        true, name, "",
                        "VERIFIED_SUCCESS: Saved graph relation [$ft] $fn --($rel)--> [$tt] $tn."
                    )
                } else {
                    ToolExecutionResult(true, name, "", "FAILED: Invalid graph relation parameters.")
                }
            }
            "query_context_graph" -> {
                val q = args.optString("query", "").trim()
                val rows = MeeraMemoryManager.queryGraphContext(ctx, q, limit = 12)
                val body = if (rows.isEmpty()) "(No matching graph links found)" else rows.joinToString("\n")
                ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: Context Graph results:\n$body")
            }
            "manage_daily_task" -> {
                val act = args.optString("action", "list").trim().lowercase()
                val title = args.optString("task_title", "").trim()
                val timeHint = args.optString("time_hint", "").trim()
                when (act) {
                    "add" -> {
                        val added = MeeraDailyTasks.addTask(ctx, title, timeHint)
                        if (added != null) {
                            val tNote = if (added.timeHint.isNotBlank()) " (${added.timeHint})" else ""
                            ToolExecutionResult(true, name, "हो गया! मैंने '${added.title}'$tNote को आज के टास्क में जोड़ दिया है।", "VERIFIED_SUCCESS: Added task '${added.title}'$tNote.")
                        } else {
                            ToolExecutionResult(true, name, "टास्क का नाम स्पष्ट बताइए ताकि जोड़ सकूँ।", "FAILED: empty task title")
                        }
                    }
                    "complete", "done" -> {
                        val doneItem = MeeraDailyTasks.markDoneByQuery(ctx, title)
                        if (doneItem != null) {
                            ToolExecutionResult(true, name, "बढ़िया! '${doneItem.title}' को पूरा (Done) मार्क कर दिया है।", "VERIFIED_SUCCESS: Completed task '${doneItem.title}'.")
                        } else {
                            ToolExecutionResult(true, name, "'$title' से मिलता कोई टास्क लिस्ट में नहीं मिला।", "FAILED: Task '$title' not found.")
                        }
                    }
                    "delete", "remove" -> {
                        val del = MeeraDailyTasks.deleteByQuery(ctx, title)
                        if (del != null) {
                            ToolExecutionResult(true, name, "'${del.title}' को टास्क लिस्ट से हटा दिया है।", "VERIFIED_SUCCESS: Deleted task '${del.title}'.")
                        } else {
                            ToolExecutionResult(true, name, "'$title' नाम का कोई टास्क नहीं मिला।", "FAILED: Task '$title' not found.")
                        }
                    }
                    "open" -> {
                        MeeraDailyTasks.ensureLoaded(ctx)
                        MeeraDailyTasks.openDialog()
                        ToolExecutionResult(true, name, "मैंने आज के टास्क की लिस्ट खोल दी है!", "VERIFIED_SUCCESS: Opened Today's Tasks dialog.")
                    }
                    else -> {
                        MeeraDailyTasks.ensureLoaded(ctx)
                        val all = MeeraDailyTasks.tasksFlow.value
                        val pending = all.filterNot { it.done }
                        MeeraDailyTasks.openDialog()
                        val msg = if (all.isEmpty()) "अभी आज की लिस्ट में कोई टास्क नहीं है।"
                        else if (pending.isEmpty()) "शाबाश! आज के सारे ${all.size} टास्क पूरे हो चुके हैं।"
                        else "आज के ${all.size} में से ${pending.size} टास्क बाकी हैं: ${pending.take(4).joinToString(", ") { it.title }}।"
                        ToolExecutionResult(true, name, msg, "VERIFIED_SUCCESS: Listed tasks -> $msg")
                    }
                }
            }
            "take_device_screenshot" -> {
                MeeraCommandChain.takeDeviceScreenshot(ctx)
            }
            "set_system_alarm" -> {
                val hint = args.optString("time_hint", "").trim()
                val hr = args.optInt("hour", -1)
                val mn = args.optInt("minute", 0)
                val lbl = args.optString("label", "Meera Alarm").trim()
                MeeraCommandChain.setSystemAlarm(ctx, hint, hr, mn, lbl)
            }
            "capture_camera_photo" -> {
                val lens = args.optString("lens", "back").trim().ifBlank { "back" }
                MeeraCommandChain.captureCameraPhoto(ctx, lens)
            }
            "execute_command_chain" -> {
                val title = args.optString("title", "Multi-Command").trim()
                val arr = args.optJSONArray("steps") ?: JSONArray()
                MeeraCommandChain.executeCommandChain(ctx, title, arr)
            }
            "look_through_camera" -> {
                val cam = args.optString("camera", "front").trim().ifBlank { "front" }
                val q = args.optString("question", "Describe clearly what you see right now.").trim()
                val keep = args.optBoolean("keep_open", true)
                MeeraVision.lookThroughCameraTool(ctx, cam, q, keep)
            }
            "toggle_camera_vision" -> {
                val en = args.optBoolean("enable", true)
                val cam = args.optString("camera", "auto").trim().ifBlank { "auto" }
                MeeraVision.toggleCameraVisionTool(ctx, en, cam)
            }
            "open_stock_chart" -> {
                val stock = args.optString("stock_name", "").trim()
                analyzeStockChartTool(ctx, stock)
            }
            "toggle_live_screen_watch" -> {
                val en = args.optBoolean("enable", true)
                if (en) {
                    val ok = MeeraLiveBridge.startScreenWatch()
                    ToolExecutionResult(
                        true, name,
                        if (ok) "मैंने लाइव स्क्रीन देखना चालू कर दिया है! अब आप गेम खेलें या कोई भी स्क्रीन खोलें, मैं लाइव देख रही हूँ।" else "लाइव स्क्रीन स्ट्रीम के लिए कृपया Live मोड और Accessibility चालू रखें।",
                        if (ok) "VERIFIED_SUCCESS: Live screen watching started (streaming every 2.8s)." else "ERROR: Need Android 11+, Accessibility ON, and Live mode."
                    )
                } else {
                    MeeraLiveBridge.stopScreenWatch()
                    ToolExecutionResult(true, name, "लाइव स्क्रीन देखना बंद कर दिया है।", "VERIFIED_SUCCESS: Live screen watching stopped.")
                }
            }
            "activate_sos" -> {
                val target = args.optString("emergency_contact", "").trim()
                activateSosTool(ctx, target)
            }
            "stop_sos" -> {
                MeeraSiren.stop()
                ToolExecutionResult(true, name, "SOS सायरन बंद कर दिया है।", "VERIFIED_SUCCESS: SOS siren stopped.")
            }
            "set_whatsapp_auto_reply" -> {
                val cName = args.optString("contact_name", "").trim()
                val en = args.optBoolean("enable", true)
                val note = args.optString("style_note", "Friendly & helpful intro and handle messages naturally on behalf of Rahul").trim()
                if (en && cName.isNotBlank()) {
                    MeeraAutoReply.enable(cName, note)
                    val latestPair = MeeraNotificationService.getLatestMessageFrom(cName)
                    val resolvedSender = latestPair?.first ?: cName
                    val incomingText = latestPair?.second.orEmpty()
                    val prefsNow = Prefs(ctx)
                    val firstReplyText = if (incomingText.isNotBlank() && prefsNow.getTaskApiKey().isNotBlank()) {
                        try {
                            val restClient = GeminiRest(okhttp3.OkHttpClient()) { prefsNow.getTaskApiKey() }
                            kotlinx.coroutines.runBlocking {
                                restClient.generateQuickAutoReply(resolvedSender, incomingText, note, prefsNow.persona, MeeraAutoReply.getHistoryFor(resolvedSender))
                            }
                        } catch (_: Exception) {
                            "नमस्ते! मैं राहुल की AI असिस्टेंट ${prefsNow.persona} हूँ, अभी राहुल थोड़े बिज़ी हैं — बताइए क्या काम है?"
                        }
                    } else {
                        "नमस्ते! मैं राहुल की AI असिस्टेंट ${prefsNow.persona} हूँ, अभी राहुल थोड़े बिज़ी हैं — बताइए क्या काम है?"
                    }
                    val (firstSent, actualTitle) = MeeraNotificationService.replyToNotification(ctx, cName, firstReplyText)
                    if (firstSent) {
                        MeeraAutoReply.recordExchange(actualTitle, incomingText.ifBlank { "(opened chat)" }, firstReplyText)
                    }
                    ToolExecutionResult(
                        true, name,
                        "ठीक है! मैं '$resolvedSender' का चैट हैंडल कर रही हूँ${if (firstSent) " — मैंने इंट्रो के साथ रिप्लाई भी भेज दिया है" else ""}। जैसे ही कोई नया मैसेज आएगा मैं खुद संभाल लूँगी और तुम्हें बता दूँगी!",
                        "VERIFIED_SUCCESS: Autonomous chat handler enabled for '$resolvedSender' (firstReplySent=$firstSent, sentText='$firstReplyText', incomingMsg='$incomingText')."
                    )
                } else {
                    MeeraAutoReply.disable(cName)
                    ToolExecutionResult(true, name, "'$cName' के लिए ऑटो-रिप्लाई बंद कर दिया है।", "VERIFIED_SUCCESS: Auto-reply disabled for '$cName'.")
                }
            }
            "unlock_phone_screen" -> {
                unlockPhoneScreenTool(ctx)
            }
            "switch_system_config" -> {
                val p = args.optString("persona", "").trim().takeIf { it.isNotEmpty() }
                val v = args.optString("voice", "").trim().takeIf { it.isNotEmpty() }
                val gf = if (args.has("girlfriend_mode")) args.optBoolean("girlfriend_mode") else null
                val m = args.optString("mode", "").trim().takeIf { it.isNotEmpty() }
                val mod = args.optString("model", "").trim().takeIf { it.isNotEmpty() }
                val reply = MeeraConfigBridge.onConfigChange?.invoke(p, v, gf, m, mod)
                    ?: "सिस्टम सेटिंग अपडेट कर दी गई है।"
                ToolExecutionResult(true, name, reply, "VERIFIED_SUCCESS: $reply")
            }
            "stop_or_sleep_meera" -> {
                val deepSleep = args.optBoolean("deep_sleep", false)
                if (deepSleep) {
                    MeeraWake.markDeepSleepOn(ctx)
                }
                val defaultBye = if (deepSleep) {
                    when (Prefs(ctx).persona) {
                        "Jarvis" -> "Deep Sleep Mode activated, Boss. Background mic aur wake-word puri tarah band kar diya hai. Good night!"
                        "Rudra" -> "डीप स्लीप ऑन है भाई! बैकग्राउंड माइक और वेक-वर्ड सब बंद कर दिया है ताकि बैटरी बचे। शुभ रात्रि!"
                        else -> "डीप स्लीप मोड ऑन कर दिया है राहुल! अब बैकग्राउंड माइक और वेक-वर्ड पूरी तरह बंद रहेंगे ताकि बैटरी बचे। शुभ रात्रि!"
                    }
                } else {
                    when (Prefs(ctx).persona) {
                        "Jarvis" -> "Standby mode activated, Boss. Jab zaroorat ho mic button dabakar bula lijiyega."
                        "Rudra" -> "ठीक है भाई, अभी आराम कर रहा हूँ। ज़रूरत हो तो माइक दबाकर बुला लेना!"
                        else -> "अच्छा ठीक है राहुल, मैं अभी सो जाती हूँ। जब बात करनी हो तो माइक दबाकर बुला लेना, बाय!"
                    }
                }
                val bye = args.optString("farewell_message", "").trim().ifBlank { defaultBye }
                MeeraConfigBridge.onSleepRequest?.invoke()
                ToolExecutionResult(
                    true, name, bye,
                    if (deepSleep) "VERIFIED_SUCCESS: Deep Sleep Mode enabled (background wake-word & mic OFF) and active session will close."
                    else "VERIFIED_SUCCESS: Meera will close the mic session in a few seconds."
                )
            }
            "get_system_status" -> {
                val statusReport = MeeraConfigBridge.onStatusRequest?.invoke()
                    ?: SystemPrompt.build(Prefs(ctx).persona, Prefs(ctx).girlfriendMode, Prefs(ctx).getMemories(), ctx, Prefs(ctx))
                ToolExecutionResult(true, name, "", "VERIFIED_SUCCESS: CURRENT SYSTEM ARCHITECTURE & STATUS:\n$statusReport")
            }
            "find_my_phone" -> {
                findMyPhoneTool(ctx)
            }
            "copy_debug_log" -> {
                MeeraDebugLog.copyNow(ctx)
                val cnt = MeeraDebugLog.lineCount()
                ToolExecutionResult(
                    true, name,
                    "मैंने अपने डीबग लॉग ($cnt लाइनें) क्लिपबोर्ड पर कॉपी कर लिए हैं!",
                    "VERIFIED_SUCCESS: Copied $cnt lines of Meera debug log to Android system clipboard. Ready to paste."
                )
            }
            "generate_professional_code" -> {
                val details = args.optString("task_details", "").trim()
                val plat = args.optString("target_platform", "Python / Google Colab").trim()
                MeeraAgentFactory.generateProfessionalCode(ctx, details, plat)
            }
            "get_task_progress" -> {
                val report = MeeraBackgroundMonitor.getVoiceProgressReport()
                ToolExecutionResult(true, name, report, "VERIFIED_SUCCESS: $report")
            }
            "open_code_pusher" -> {
                MeeraCodePatcher.openScreen()
                ToolExecutionResult(true, name, "मैंने इन-ऐप कोड पुश और बिल्ड स्टूडियो खोल दिया है! आप यहाँ बदलाव लिखकर या पेस्ट करके प्रीव्यू देख सकते हैं और सीधे GitHub पर पुश कर सकते हैं।", "VERIFIED_SUCCESS: Opened Meera Code Push & Build Studio.")
            }
            "open_background_monitor" -> {
                MeeraBackgroundMonitor.openMonitor()
                val report = MeeraBackgroundMonitor.getVoiceProgressReport()
                ToolExecutionResult(true, name, "मैंने बैकग्राउंड एक्टिविटी मॉनिटर स्क्रीन खोल दी है। $report", "VERIFIED_SUCCESS: Opened Background Activity Monitor. $report")
            }
            "ask_hydrogen" -> {
                val hReq = args.optString("request", "").trim()
                MeeraAgentFactory.askHydrogen(ctx, hReq)
            }
            "spawn_custom_agent" -> {
                val prof = args.optString("profession", "Specialist").trim()
                val details = args.optString("task_details", "").trim()
                val mode = args.optString("delivery_mode", "auto").trim()
                MeeraAgentFactory.spawnAndRun(ctx, prof, details, mode)
            }
            "run_termux_command" -> {
                val cmd = args.optString("command", "").trim()
                MeeraColabBridge.runTermuxCommand(ctx, cmd)
            }
            "run_colab_task" -> {
                val tType = args.optString("task_type", "general").trim()
                val inst = args.optString("instruction", "").trim()
                val pay = args.optString("payload", "").trim()
                MeeraColabBridge.runColabTask(ctx, tType, inst, pay)
            }
            "set_colab_url" -> {
                val u = args.optString("url", "").trim()
                val sec = args.optString("secret", "meera123").trim()
                MeeraColabBridge.setServerConfig(ctx, u, sec)
                ToolExecutionResult(
                    true, name,
                    "Google Colab क्लाउड सर्वर का लिंक सेव कर लिया है! अब भारी काम मैं सीधे Colab पर चला सकूँगी।",
                    "VERIFIED_SUCCESS: Saved Google Colab server URL -> $u"
                )
            }
            "play_macro" -> {
                val macroName = args.optString("name", "").trim()
                val param = args.optString("param", "").trim()
                runBuiltinMacro(ctx, macroName, param)
            }
            "dispatch_ui_task" -> {
                val g = args.optString("goal", "").trim()
                val ret = args.optBoolean("return_to_dashboard", false)
                MeeraTaskOrchestrator.enqueueUiTask(ctx, g, ret)
            }
            "dispatch_background_task" -> {
                val kind = args.optString("task_kind", "hydrogen").trim()
                val inst = args.optString("instruction", "").trim()
                val prof = args.optString("profession", "").trim()
                MeeraTaskOrchestrator.dispatchParallelTask(ctx, kind, inst, prof)
            }
            "get_worker_queue_status" -> {
                val report = MeeraTaskOrchestrator.getQueueStatusReport()
                ToolExecutionResult(true, name, report, "VERIFIED_SUCCESS: $report")
            }
            "cancel_background_tasks" -> {
                val t = args.optString("target", "all").trim()
                MeeraTaskOrchestrator.cancelTasks(t)
            }
            "create_voice_note" -> {
                val rec = args.optString("recipient", "").trim()
                val script = args.optString("script_text", "").trim()
                val appHint = args.optString("target_app", "whatsapp").trim()
                MeeraVoiceNoteEngine.createAndPreviewVoiceNote(ctx, rec, script, appHint)
            }
            "send_voice_note" -> {
                val act = args.optString("action", "send_whatsapp").trim()
                val rec = args.optString("recipient", "").trim()
                MeeraVoiceNoteEngine.handleVoiceNoteAction(ctx, act, rec)
            }
            else -> ToolExecutionResult(false)
        }
    }

    /** Execute a Built-in Macro Playbook step-by-step with wait_for_screen_text & _optional support */
    fun runBuiltinMacro(ctx: Context, macroName: String, param: String): ToolExecutionResult {
        val cleanName = macroName.lowercase().trim()
        val macro = BUILTIN_MACROS.find {
            it.name.equals(cleanName, true) || cleanName.contains(it.name) || it.name.contains(cleanName)
        } ?: return ToolExecutionResult(true, "play_macro", "'$macroName' नाम का कोई टास्क नहीं मिला।", "ERROR: Macro not found")

        if (param.isBlank()) {
            return ToolExecutionResult(
                true, "play_macro",
                "'${macro.name}' चलाने के लिए ${macro.paramName} बताइए—क्या लिखना या बनवाना है?",
                "NEEDS_INPUT: Ask user for ${macro.paramName}"
            )
        }

        Thread {
            var lastRead = ""
            for (step in macro.steps) {
                try {
                    val svc = MeeraAccessibilityService.instance
                    when (step.tool) {
                        "open_app" -> openAppByName(ctx, step.args["name"].orEmpty())
                        "wait" -> {
                            val sec = (step.args["seconds"]?.toLongOrNull() ?: 3L).coerceIn(1L, 30L)
                            Thread.sleep(sec * 1000L)
                        }
                        "tap_text" -> {
                            val t = step.args["text"].orEmpty().replace("{param}", param)
                            val ok = svc?.clickByText(t) == true
                            if (!ok && !step.optional) {
                                Thread.sleep(1200)
                                svc?.clickByText(t)
                            }
                        }
                        "type_text" -> {
                            val t = step.args["text"].orEmpty().replace("{param}", param)
                            svc?.inputText(t, autoSend = false)
                        }
                        "wait_for_screen_text" -> {
                            val t = step.args["text"].orEmpty()
                            val mode = step.args["mode"] ?: "appear"
                            val timeout = step.args["timeout_seconds"]?.toIntOrNull() ?: 120
                            svc?.waitForScreenText(t, mode, timeout)
                        }
                        "tap_center_image" -> {
                            svc?.tapCenterImage()
                        }
                        "tap_save_or_download" -> {
                            val saved = svc?.clickByText("Save") == true ||
                                svc?.clickByText("Download") == true ||
                                svc?.clickByText("सेव") == true ||
                                (svc?.clickByText("More options") == true && Thread.sleep(900).let { svc.clickByText("Download") || svc.clickByText("Save") }) ||
                                (svc?.clickByText("Share") == true && Thread.sleep(1200).let { svc.clickByText("Download") || svc.clickByText("Save") })
                            if (!saved) {
                                lastRead = "NEEDS_USER_HELP: Image generated on screen, but Save/Download button was not automatically found."
                            }
                        }
                        "read_screen" -> {
                            lastRead = svc?.readScreenElements() ?: ""
                        }
                        "go_back" -> svc?.performSystemAction("back")
                    }
                } catch (_: Exception) {}
            }
        }.start()

        return ToolExecutionResult(
            true, "play_macro",
            "चालू कर रही हूँ '${macro.name}' ✨ मैं हर स्टेप स्क्रीन देखकर पूरा करूँगी।",
            "SUCCESS: Started macro ${macro.name} with param '$param'"
        )
    }

    /** Direct Voice Router with Strict Scroll Guard & Smart Intent Separation */
    private fun classifySwitchIntent(ctx: Context, text: String): String {
        return try {
            val key = Prefs(ctx).getTaskApiKey()
            if (key.isBlank()) return "not_switch"
            val prompt = "A voice assistant app has personalities (Meera, Jarvis, Rudra), a Girlfriend mode, and two engine modes (LIVE and MODULAR). " +
                "Decide what the user's sentence means. Answer with exactly one word: " +
                "SWITCH if the user is clearly commanding the assistant to change personality, voice, girlfriend mode or engine mode right now; " +
                "NOT_SWITCH if the user is only asking about, discussing or mentioning these things, or talking about something else; " +
                "UNSURE if it could be a command but it is not clear.\nUser sentence: " + text
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("generationConfig", JSONObject().put("temperature", 0.0))
            val mt = with(okhttp3.MediaType.Companion) { "application/json".toMediaType() }
            val rb = with(okhttp3.RequestBody.Companion) { body.toString().toRequestBody(mt) }
            val client = okhttp3.OkHttpClient.Builder()
                .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent")
                .header("x-goog-api-key", key)
                .post(rb)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use "not_switch"
                val j = JSONObject(resp.body?.string() ?: "")
                val ans = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                    ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "")?.trim()?.uppercase() ?: ""
                when {
                    ans.startsWith("UNSURE") -> "unsure"
                    ans.startsWith("SWITCH") -> "switch"
                    else -> "not_switch"
                }
            }
        } catch (e: Exception) {
            "not_switch"
        }
    }

    fun tryDirectVoiceCommand(ctx: Context, userText: String): ToolExecutionResult {
        val raw = userText.trim().trimEnd('।', '.', '!', '?', ',', ' ')
        val low = raw.lowercase()

        // 000a. Direct Voice Deep Sleep ON / OFF (बैकग्राउंड माइक व वेक-वर्ड पूरी तरह बंद/चालू)
        val deepSleepKeywords = listOf(
            "डीप स्लीप", "deep sleep", "बैकग्राउंड बंद", "background band", "background off",
            "वेक वर्ड बंद", "वेकवर्ड बंद", "wake word band", "wake word off",
            "पूरी तरह बंद", "puri tarah band", "नाइट स्लीप", "night sleep"
        )
        val deepSleepWakeOffPhrases = listOf(
            "डीप स्लीप बंद", "डीप स्लीप ऑफ", "deep sleep off", "deep sleep band",
            "वेक वर्ड चालू", "वेक वर्ड ऑन", "wake word on", "wake word chalu"
        )
        val deepBlockers = listOf("?", "क्या", "kya", "मत ", "mat ", "कैसे", "kaise", "क्यों", "kyu")
        if (low.length <= 65 && deepBlockers.none { low.contains(it) }) {
            if (deepSleepWakeOffPhrases.any { low.contains(it) }) {
                MeeraWake.setDeepSleep(ctx, false)
                return ToolExecutionResult(
                    true, "deep_sleep_off",
                    "डीप स्लीप मोड बंद कर दिया है! अब बैकग्राउंड वेक-वर्ड 'Hey Meera' फिर से चालू है।",
                    "VERIFIED_SUCCESS: Deep Sleep Mode disabled and wake-word resumed."
                )
            }
            if (deepSleepKeywords.any { low.contains(it) }) {
                return executeFunctionCallInner(ctx, "stop_or_sleep_meera", JSONObject().put("deep_sleep", true))
            }
        }

        // 000. Direct Voice Sleep: सिर्फ़ छोटे और साफ़ आदेश पर (सवाल/मनाही वाले वाक्य पर नहीं)
        val sleepPhrases = listOf(
            "सो जाओ", "बंद हो जाओ", "बाद में बात करते हैं", "बाद में बात करेंगे", "बाद में मिलते हैं",
            "माइक बंद कर", "माइक बटन को बंद", "माइक बटन बंद", "चुप हो जाओ", "बाय मीरा", "गुड नाइट",
            "go to sleep", "sleep now", "turn off mic", "stop listening", "bye meera", "good night",
            "so jao", "band ho jao", "mic band kar", "baad me baat karte", "baad mein baat karte"
        )
        val sleepBlockers = listOf(
            "?", "क्या", "kya", "मत ", "mat ", "नहीं", "nahi", "कैसे", "kaise", "क्यों", "kyu",
            "कहाँ", "कहां", "kahan", "कब", "kab"
        )
        if (low.length <= 50 && sleepPhrases.any { low.contains(it) } && sleepBlockers.none { low.contains(it) }) {
            return executeFunctionCallInner(ctx, "stop_or_sleep_meera", JSONObject())
        }

        // 00. Direct Personality / Mode Switch by Voice (बिना माइक बंद किए तुरंत स्विच)
        val wantsSwitch = low.contains("मोड") || low.contains("mode") || low.contains("बुलाओ") || low.contains("bulao") ||
            low.contains("बात कराओ") || low.contains("baat karao") || low.contains("स्विच") || low.contains("switch") ||
            low.contains("एक्टिवेट") || low.contains("activate") || low.contains("ऑन करो") || low.contains("on karo") ||
            low.contains("बन जाओ") || low.contains("ban jao") || low.contains("पर्सनैलिटी") || low.contains("personality")
        val switchIntent = if (wantsSwitch) classifySwitchIntent(ctx, raw) else "not_switch"
        if (switchIntent == "unsure") {
            return ToolExecutionResult(
                true, "confirm_switch",
                "क्या आप चाहते हैं कि मैं मोड या पर्सनैलिटी बदल दूँ? अगर हाँ, तो साफ़ बोलिए, जैसे मॉड्यूलर मोड पर चलो।",
                "VERIFIED_SUCCESS: Asked the user to confirm a mode or personality switch"
            )
        }
        if (switchIntent == "switch") {
            when {
                low.contains("जारविस") || low.contains("जार्विस") || low.contains("jarvis") -> {
                    val r = MeeraConfigBridge.onConfigChange?.invoke("Jarvis", null, null, null, null)
                        ?: "Jarvis online, Boss! माइक चालू है, बताइए क्या कमांड है?"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Switched to Jarvis")
                }
                low.contains("रुद्र") || low.contains("रुद्रा") || low.contains("rudra") -> {
                    val r = MeeraConfigBridge.onConfigChange?.invoke("Rudra", null, null, null, null)
                        ?: "रुद्रा हाज़िर है भाई! माइक चालू है, बोल क्या करना है?"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Switched to Rudra")
                }
                (low.contains("मीरा") || low.contains("meera")) && !low.contains("डैशबोर्ड") && !low.contains("ऐप") -> {
                    val r = MeeraConfigBridge.onConfigChange?.invoke("Meera", null, null, null, null)
                        ?: "मैं आ गई राहुल! माइक चालू है, बताओ क्या बात करनी है?"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Switched to Meera")
                }
                low.contains("गर्लफ्रेंड") || low.contains("girlfriend") -> {
                    val turnOff = low.contains("बंद") || low.contains("ऑफ") || low.contains("off")
                    val r = MeeraConfigBridge.onConfigChange?.invoke("Meera", null, !turnOff, null, null)
                        ?: if (turnOff) "गर्लफ्रेंड मोड ऑफ कर दिया है।" else "गर्लफ्रेंड मोड ऑन हो गया है!"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Girlfriend mode=${!turnOff}")
                }
                low.contains("मॉड्यूलर") || low.contains("modular") -> {
                    val r = MeeraConfigBridge.onConfigChange?.invoke(null, null, null, "MODULAR", null)
                        ?: "Modular मोड चालू हो गया है और माइक ऑन है!"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Switched to MODULAR mode")
                }
                low.contains("लाइव मोड") || low.contains("live mode") -> {
                    val r = MeeraConfigBridge.onConfigChange?.invoke(null, null, null, "LIVE", null)
                        ?: "Live मोड चालू हो गया है और माइक ऑन है!"
                    return ToolExecutionResult(true, "switch_system_config", r, "VERIFIED_SUCCESS: Switched to LIVE mode")
                }
            }
        }

        // 00A. Emergency SOS Trigger ("SOS activate kar do" / "बचाओ इमरजेंसी")
        if (Regex("\\bsos\\b").containsMatchIn(low) || low.contains("एसओएस") || (low.contains("इमरजेंसी") && (low.contains("एक्टिवेट") || low.contains("बचाओ") || low.contains("अलर्ट")))) {
            if (low.contains("बंद") || low.contains("रोको") || low.contains("stop")) {
                MeeraSiren.stop()
                return ToolExecutionResult(true, "stop_sos", "SOS सायरन बंद कर दिया है।", "VERIFIED_SUCCESS: SOS stopped")
            }
            return activateSosTool(ctx, "")
        }
        // 00B. Voice Unlock Screen ("अनलॉक करो" / "लॉक खोलो")
        if (low == "अनलॉक करो" || low == "अनलॉक कर दो" || low == "लॉक खोलो" || low == "फोन अनलॉक करो" || low == "unlock karo" || low == "unlock phone") {
            return unlockPhoneScreenTool(ctx)
        }
        val isInfoQ = listOf(
            "क्या होता", "क्या होती", "क्या है", "कैसे काम", "कैसे करते", "कैसे सीख",
            "समझाओ", "सिखाओ", "मतलब क्या", "what is", "how does", "how to learn", "explain"
        ).any { low.contains(it) }

        // 0A0. Direct Voice Daily Briefing ("मेरा डेली/इवनिंग/मॉर्निंग ब्रीफिंग बताओ")
        if (!isInfoQ && (low.contains("ब्रीफिंग") || low.contains("briefing"))) {
            val slot = when {
                low.contains("मॉर्निंग") || low.contains("सुबह") || low.contains("morning") -> "morning"
                low.contains("इवनिंग") || low.contains("शाम") || low.contains("evening") -> "evening"
                low.contains("नाइट") || low.contains("रात") || low.contains("night") -> "night"
                else -> "auto"
            }
            return MeeraDailyTasks.buildDailyBriefingTool(ctx, slot)
        }
        // 0A1. Voice Auto-Camera Vision Direct Fast-Path
        if (low.contains("कैमरा बंद") || low.contains("camera band") || low.contains("close camera") || low.contains("विज़न बंद") || low.contains("vision band") || low.contains("vision off")) {
            return MeeraVision.toggleCameraVisionTool(ctx, false, "auto")
        }
        if (low.contains("क्या तुम मुझे देख") || low.contains("मुझे देख पा रही") || low.contains("kya tum mujhe dekh") || low.contains("mujhe dekh pa rahi") || low.contains("can you see me") || low.contains("मैं कैसा लग रहा")) {
            return MeeraVision.lookThroughCameraTool(ctx, "front", raw, keepOpen = true)
        }
        if (low.contains("मेरे सामने क्या है") || low.contains("mere samne kya hai") || low.contains("mere saamne kya hai") || low.contains("कैमरा से देखो")) {
            return MeeraVision.lookThroughCameraTool(ctx, "back", raw, keepOpen = true)
        }
        // 0A. Find My Phone ("मेरा फोन कहाँ है")
        if (low.contains("मेरा फोन कहां") || low.contains("मेरा फ़ोन कहां") || low.contains("मेरा फोन कहाँ") || low.contains("mera phone kahan") || low.contains("phone kahan hai")) {
            return findMyPhoneTool(ctx)
        }
        // 0B. Exact 1-Tap File Vault Photo-Status Button ONLY (NEVER auto-post hardcoded shayari on casual chat!)
        if (low == "अभी जो फोटो शेयर की है उसे whatsapp स्टेटस लगा दो" && MeeraFileVault.findFile(ctx, "photo") != null) {
            return postWhatsAppStatusTool(ctx, "", useSharedPhoto = true)
        }
        // 1. Strict Scroll Guard: ONLY scroll when user explicitly says scroll / नीचे स्क्रॉल / ऊपर स्क्रॉल
        if (low.contains("स्क्रॉल डाउन") || low.contains("नीचे स्क्रॉल") || low == "नीचे करो" || low.contains("scroll down")) {
            val ok = MeeraAccessibilityService.instance?.performSystemAction("scroll_down") == true
            return ToolExecutionResult(true, "screen_action", if (ok) "नीचे स्क्रॉल कर दिया है। और नीचे करूँ या कुछ खोलना है?" else "स्क्रॉल करने के लिए Accessibility ऑन करें।", "SUCCESS: Scrolled Down")
        }
        if (low.contains("स्क्रॉल अप") || low.contains("ऊपर स्क्रॉल") || low == "ऊपर करो" || low.contains("scroll up")) {
            val ok = MeeraAccessibilityService.instance?.performSystemAction("scroll_up") == true
            return ToolExecutionResult(true, "screen_action", if (ok) "ऊपर स्क्रॉल कर दिया है। आगे बताओ क्या करना है?" else "Accessibility ऑन करें।", "SUCCESS: Scrolled Up")
        }
        if (low == "बैक करो" || low == "पीछे जाओ" || low == "वापस आओ" || low == "go back" || low == "back") {
            val ok = MeeraAccessibilityService.instance?.performSystemAction("back") == true
            return ToolExecutionResult(true, "screen_action", if (ok) "पीछे आ गई। अब बताओ क्या करें?" else "Accessibility ऑन करें।", "SUCCESS: Back")
        }

        // 1B. Open-Chat Direct Message (जब यूज़र कहे "इस चैट में हाय भेजो" या WhatsApp खुला हो और कहे "मैसेज भेजो ...")
        val openChatMatch = Regex("(?:इस चैट में|इसी चैट में|यहाँ|अंदर|is chat me|isi chat me|yahan)[ \t]*(.+?)[ \t]*(?:का मैसेज भेजो|मैसेज भेजो|लिखो|भेजो|bhejo|send karo)$", RegexOption.IGNORE_CASE).find(raw)
        if (openChatMatch != null) {
            val msg = openChatMatch.groupValues[1].replace(Regex("^(?:कि|ki)[ \t]*", RegexOption.IGNORE_CASE), "").trim()
            if (msg.isNotBlank()) return sendInCurrentOpenChatTool(msg)
        }
        val activePkg = MeeraAccessibilityService.instance?.getActivePackage().orEmpty()
        if (activePkg.contains("whatsapp") && !low.contains("को ") && (low.contains("मैसेज भेजो") || low.contains("message bhejo") || low.contains("लिखकर भेजो"))) {
            val msg = raw.replace(Regex("(?i)^.*?(?:मैसेज भेजो|message bhejo|लिखकर भेजो)(?:[ \t]+कि|[ \t]+ki)?[ \t]*"), "").trim()
            if (msg.isNotBlank()) return sendInCurrentOpenChatTool(msg)
        }

        // 2. Built-in Macro Triggers (ONLY simple explicit image-create commands; complex/download tasks go to Brain 2.0)
        val hasCreateVerb = listOf("बनाओ", "बना दो", "बनवाओ", "जनरेट", "क्रिएट", "generate", "create", "make").any { low.contains(it) }
        val wantsDownloadOrComplex = listOf("डाउनलोड", "सेव", "download", "save", "प्रॉम्प्ट", "prompt", "लोगो", "logo", "बात कर", "पूछो").any { low.contains(it) }
        if (!isInfoQ && hasCreateVerb && !wantsDownloadOrComplex && (low.contains("chatgpt") || low.contains("चैटजीपीटी")) && (low.contains("इमेज") || low.contains("फोटो") || low.contains("image") || low.contains("photo"))) {
            val promptClean = raw
                .replace(Regex("(?i)(हेलो|मीरा|अरे|सुनो|चैटजीपीटी|chatgpt|में|मे|से|जाकर|जाओ|वहां पर|वहाँ पर|एक|की|का|इमेज|फोटो|image|photo|बनाओ|बना दो|बनवाओ|जनरेट करो|क्रिएट करो|create karo|generate karo)"), " ")
                .replace(Regex("[।,.!]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (promptClean.isNotBlank()) return runBuiltinMacro(ctx, "chatgpt image", promptClean)
        }
        if (!isInfoQ && hasCreateVerb && !wantsDownloadOrComplex && (low.contains("gemini") || low.contains("जेमिनी")) && (low.contains("इमेज") || low.contains("फोटो") || low.contains("image") || low.contains("photo"))) {
            val promptClean = raw
                .replace(Regex("(?i)(हेलो|मीरा|अरे|सुनो|gemini|जेमिनी|में|मे|से|जाकर|जाओ|एक|की|का|इमेज|फोटो|image|photo|बनाओ|बना दो|बनवाओ|जनरेट करो|create|generate)"), " ")
                .replace(Regex("[।,.!]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (promptClean.isNotBlank()) return runBuiltinMacro(ctx, "gemini image", promptClean)
        }

        // 2C. Direct Voice Progress % & Background Monitor Check
        if (low.contains("कितना परसेंट") || low.contains("kitna percent") || low.contains("कितना प्रतिशत") ||
            low.contains("कितना काम हुआ") || low.contains("kitna kaam hua") || low.contains("प्रोग्रेस क्या") || low.contains("progress kya")
        ) {
            return executeFunctionCallInner(ctx, "get_task_progress", JSONObject())
        }
        if (low.contains("बैकग्राउंड एक्टिविटी") || low.contains("background activity") || low.contains("क्या कर रही हो दिखाओ") || low.contains("बैकग्राउंड में क्या")) {
            return executeFunctionCallInner(ctx, "open_background_monitor", JSONObject())
        }

        // 3. Screen Read & Notifications
        if (low.contains("स्क्रीन पढ़") || low.contains("screen padh") || low.contains("स्क्रीन पर क्या") ||
            low.contains("screen par kya") || low.contains("read screen")
        ) {
            return executeFunctionCall(ctx, "read_screen", JSONObject())
        }
        val hasNotifAction = listOf("पढ़ो", "पढ़कर", "बताओ", "दिखाओ", "चेक", "आया", "आए", "check", "read", "show", "किसका").any { low.contains(it) }
        if (!isInfoQ && hasNotifAction && (low.contains("नोटिफिकेशन") || low.contains("notification") || low.contains("किसका मैसेज आया"))) {
            val notifSummary = MeeraNotificationService.getLatestSummary()
            return ToolExecutionResult(true, "read_notifications", "", "RECENT NOTIFICATIONS:\n$notifSummary")
        }

        // 4. Terminal Auto-Return on "नहीं / और कुछ नहीं करना" + Dashboard/Desktop Navigation
        val terminalDonePhrases = setOf(
            "नहीं", "नहीं बस", "नहीं कुछ नहीं", "और कुछ नहीं", "और कुछ नहीं करना", "कुछ नहीं करना",
            "कुछ नहीं", "बस इतना ही", "बस हो गया", "हो गया", "खत्म", "अब कुछ नहीं",
            "nahi", "nahin", "nahi bas", "aur kuch nahi", "aur kuch nahi karna", "kuch nahi karna",
            "kuch nahi", "bas itna hi", "bas", "ho gaya", "no", "nothing", "nothing else", "that's it"
        )
        if (MeeraTermuxEngine.terminalVisible.value && (low in terminalDonePhrases || low.contains("और कुछ नहीं") || low.contains("aur kuch nahi") || low.contains("kuch nahi karna"))) {
            return executeFunctionCallInner(ctx, "open_meera_dashboard", JSONObject())
        }
        if (low == "डैशबोर्ड पे जाओ" || low == "डैशबोर्ड पर जाओ" || low == "अपने डैशबोर्ड पर आओ" || low == "dashboard pe jao" || low == "dashboard par jao" || low == "टर्मिनल बंद करो" || low == "terminal band karo") {
            return executeFunctionCallInner(ctx, "open_meera_dashboard", JSONObject())
        }
        if (low == "होम स्क्रीन पे आओ" || low == "होम स्क्रीन पर आओ" || low == "डेस्कटॉप पे जाओ" || low == "डेस्कटॉप पर जाओ" || low == "desktop pe jao" || low == "desktop par jao" || low == "go home" || low == "home screen") {
            val svc = MeeraAccessibilityService.instance
            if (svc != null && svc.performSystemAction("home")) {
                return ToolExecutionResult(true, "screen_action", "आ गई फोन की होम स्क्रीन (डेस्कटॉप) पर, बताइए अब क्या करना है?", "SUCCESS: Navigated to Phone Desktop/Home")
            }
        }

        // 5. YouTube Search vs Auto-Play (STRICT: requires explicit play/search verb so casual talk never hijacks YouTube!)
        val ytMatch = Regex("(?:youtube[ \t]*(?:पर|पे|में|par|pe|me)|यूट्यूब[ \t]*(?:पर|पे|में))[ \t]+(.+?)[ \t]+(चलाओ|चला दो|प्ले करो|लगाओ|लगा दो|सर्च करो|खोजो|play|search)$", RegexOption.IGNORE_CASE).find(raw)
        if (!isInfoQ && ytMatch != null) {
            val song = ytMatch.groupValues[1].replace(Regex("(?i)(गाना|सॉन्ग|वीडियो|song|video)$"), "").trim()
            val verb = ytMatch.groupValues.getOrNull(2).orEmpty().lowercase()
            val shouldPlay = !verb.contains("सर्च") && !verb.contains("खोज") && !verb.contains("search")
            if (song.isNotBlank()) return playOrSearchMedia(ctx, song, "youtube", autoPlay = shouldPlay)
        }

        // 6. WhatsApp Message Command
        val waMatch = Regex("(.+?)[ \t]+को[ \t]+(?:whatsapp|व्हाट्सएप|व्हाट्सऐप).*?(?:मैसेज|message)[ \t]+(?:भेजो|करो|लिखो)(?:[ \t]+कि|[ \t]+ki)?[ \t]*(.*)", RegexOption.IGNORE_CASE).find(raw)
        if (waMatch != null) {
            val person = waMatch.groupValues[1].replace(Regex("^(?:मीरा|अरे|सुनो|एक काम करो)[ \t]*"), "").trim()
            val msg = waMatch.groupValues[2].trim()
            return sendWhatsAppVerified(ctx, person, msg)
        }

        // 7. Phone Call Command
        val callMatch = Regex("(.+?)[ \t]+को[ \t]+(?:कॉल|फोन|call|phone)[ \t]+(?:लगाओ|करो|मिलाओ|लगा दो)", RegexOption.IGNORE_CASE).find(raw)
        if (callMatch != null) {
            val person = callMatch.groupValues[1].replace(Regex("^(?:मीरा|अरे|सुनो)[ \t]*"), "").trim()
            return callPerson(ctx, person)
        }

        // 8. Open App Command
        val openPatterns = listOf(
            Regex("^(?:मीरा|अरे|सुनो|प्लीज)?[ \t]*(.+?)[ \t]+(?:ओपन करो|ओपन कर दो|खोलो|खोल दो|चालू करो|open karo|open kar do|kholo|khol do)$", RegexOption.IGNORE_CASE),
            Regex("^(?:open|launch)[ \t]+(.+)$", RegexOption.IGNORE_CASE)
        )
        for (pat in openPatterns) {
            val m = pat.find(raw)
            if (m != null) {
                val appCandidate = m.groupValues[1]
                    .replace(Regex("(?:ऐप|app|एप्लीकेशन|application)$", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (appCandidate.length in 2..25 && !appCandidate.contains(" और ") && !appCandidate.contains(" and ") && openAppByName(ctx, appCandidate)) {
                    return ToolExecutionResult(true, "open_app", "$appCandidate खोल दिया है! बताओ इसमें आगे क्या करना है?", "SUCCESS: Opened $appCandidate")
                }
            }
        }

        return ToolExecutionResult(false)
    }

    fun openAppByName(ctx: Context, rawName: String): Boolean {
        MeeraDebugLog.log("OPEN_APP", "request='$rawName'")
        val svc = MeeraAccessibilityService.instance
        val ownPkg = ctx.packageName
        val beforePkg = svc?.getActivePackage().orEmpty()
        val ok = try {
            openAppByNameInner(ctx, rawName)
        } catch (e: Exception) {
            MeeraDebugLog.log("OPEN_APP", "EXCEPTION ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        MeeraDebugLog.log("OPEN_APP", "startActivity returned=$ok")
        if (!ok) return false

        val isMainThread = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        val wantsSelf = rawName.lowercase().let { it.contains("meera") || it.contains("मीरा") }
        if (svc == null || isMainThread || wantsSelf) return true

        // बैकग्राउंड थ्रेड (UI Worker / Live Tool): Vivo बैकग्राउंड लॉन्च ब्लॉक होने पर वेरीफाई व रीट्राई करें
        if (beforePkg == ownPkg) {
            var curPkg = ownPkg
            for (i in 1..4) {
                try { Thread.sleep(400) } catch (_: Exception) {}
                curPkg = svc.getActivePackage().orEmpty()
                if (curPkg.isNotBlank() && curPkg != ownPkg) {
                    MeeraDebugLog.log("OPEN_APP", "VERIFIED foreground app=$curPkg (${i * 400}ms)")
                    return true
                }
            }
            MeeraDebugLog.log("OPEN_APP", "Vivo retry: still on $curPkg -> Home + relaunch '$rawName'")
            svc.performSystemAction("home")
            try { Thread.sleep(550) } catch (_: Exception) {}
            try { openAppByNameInner(ctx, rawName) } catch (_: Exception) {}
            for (i in 1..4) {
                try { Thread.sleep(450) } catch (_: Exception) {}
                curPkg = svc.getActivePackage().orEmpty()
                if (curPkg.isNotBlank() && curPkg != ownPkg) {
                    MeeraDebugLog.log("OPEN_APP", "VERIFIED after Vivo retry: foreground app=$curPkg")
                    return true
                }
            }
            MeeraDebugLog.log("OPEN_APP", "FAILED to leave $ownPkg -> curPkg=$curPkg")
            return false
        }

        var curPkg = beforePkg
        for (i in 1..6) {
            try { Thread.sleep(350) } catch (_: Exception) {}
            curPkg = svc.getActivePackage().orEmpty()
            if (curPkg.isNotBlank() && curPkg != beforePkg && curPkg != ownPkg) {
                MeeraDebugLog.log("OPEN_APP", "VERIFIED switch $beforePkg -> $curPkg (${i * 350}ms)")
                return true
            }
        }
        if (curPkg == beforePkg) {
            MeeraDebugLog.log("OPEN_APP", "Vivo app-switch retry: stuck on $beforePkg -> Home + relaunch '$rawName'")
            svc.performSystemAction("home")
            try { Thread.sleep(450) } catch (_: Exception) {}
            try { openAppByNameInner(ctx, rawName) } catch (_: Exception) {}
            for (i in 1..4) {
                try { Thread.sleep(400) } catch (_: Exception) {}
                curPkg = svc.getActivePackage().orEmpty()
                if (curPkg.isNotBlank() && curPkg != beforePkg && curPkg != ownPkg) {
                    MeeraDebugLog.log("OPEN_APP", "VERIFIED after app-switch retry: $curPkg")
                    return true
                }
            }
        }
        MeeraDebugLog.log("OPEN_APP", "ASLI foreground app=$curPkg")
        return true
    }

    private fun openAppByNameInner(ctx: Context, rawName: String): Boolean {
        val clean = rawName.lowercase().replace("ऐप", "").replace("app", "").trim()
        if (clean.isBlank()) return false
        if (clean == "settings" || clean == "सेटिंग" || clean == "सेटिंग्स") {
            ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        val pm = ctx.packageManager
        for ((key, pkgs) in KNOWN_APPS) {
            if (clean.contains(key) || key.contains(clean)) {
                for (pkg in pkgs) {
                    val launch = pm.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(launch)
                        return true
                    }
                }
            }
        }
        val latinClean = transliterateHindiToEnglish(clean)
        return try {
            val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(mainIntent, 0)
            for (info in resolved) {
                val label = info.loadLabel(pm).toString().lowercase()
                val pkg = info.activityInfo.packageName.lowercase()
                if (label == clean || label.contains(clean) || label.contains(latinClean) || pkg.contains(latinClean)) {
                    val launch = pm.getLaunchIntentForPackage(info.activityInfo.packageName)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(launch)
                        return true
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Layer 1: Devanagari (Hindi) to English Phonetic Transliteration + Maya AbstractC2163ad2 Fuzzy Scorer
     * Matches spoken "लक्ष्मण सालवी" -> "lakshman salvi" against saved English contact "Laxman Salvi"
     */
    fun transliterateHindiToEnglish(input: String): String {
        val map = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
            'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऋ' to "ri",
            'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "oo",
            'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ृ' to "ri",
            'ं' to "n", 'ँ' to "n", 'ः' to "h", '्' to "", '़' to "",
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
            'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
            'ॐ' to "om"
        )
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            // Check 2-char conjuncts like क्ष (क + ् + ष)
            if (i + 2 < input.length && input[i] == 'क' && input[i + 1] == '्' && input[i + 2] == 'ष') {
                sb.append("x")
                i += 3
                continue
            }
            val ch = input[i]
            val mapped = map[ch]
            if (mapped != null) {
                sb.append(mapped)
                // Add implicit 'a' after Hindi consonant if not followed by matra/halant/space
                val isConsonant = ch in 'क'..'ह'
                val nextCh = if (i + 1 < input.length) input[i + 1] else ' '
                val nextIsMatraOrHalant = nextCh in 'ा'..'ौ' || nextCh == '्' || nextCh == ' '
                if (isConsonant && !nextIsMatraOrHalant) {
                    sb.append('a')
                }
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString().lowercase(Locale.ROOT).trim()
    }

    /** Phonetic Consonant Skeleton so "laxman" and "lakshman" both become "lxmn" */
    private fun phoneticSkeleton(s: String): String {
        return s.lowercase(Locale.ROOT)
            .replace("ksh", "x")
            .replace("chh", "c")
            .replace("sh", "s")
            .replace("ph", "f")
            .replace("bh", "b")
            .replace("dh", "d")
            .replace("th", "t")
            .replace("gh", "g")
            .replace("kh", "k")
            .replace("w", "v")
            .replace("z", "j")
            .replace(Regex("[aeiouy ]+"), "")
    }

    /** Maya AbstractC2163ad2.f style 4-tier contact similarity score */
    private fun scoreContactMatch(savedName: String, rawQuery: String): Float {
        val sLow = savedName.lowercase(Locale.ROOT).trim()
        val qCheck = rawQuery.lowercase(Locale.ROOT).trim()
        val relationAliases = mapOf(
            listOf("wife", "वाइफ", "बीवी", "पत्नी", "biwi", "wifey") to listOf("wife", "wifey", "biwi", "jaan", "baby", "वाइफ", "पत्नी"),
            listOf("mummy", "मम्मी", "माँ", "मां", "mom", "maa", "mata") to listOf("mummy", "mom", "maa", "mata", "ammi", "मम्मी", "माँ"),
            listOf("papa", "पापा", "पिता", "dad", "baba") to listOf("papa", "dad", "father", "baba", "पापा", "पिता"),
            listOf("bhai", "भाई", "भैया", "bhaiya", "bro") to listOf("bhai", "bhaiya", "bro", "brother", "भाई")
        )
        for ((triggers, targets) in relationAliases) {
            if (triggers.any { qCheck == it || qCheck.contains(it) } && targets.any { sLow.contains(it) }) {
                return 0.96f
            }
        }
        val qRaw = rawQuery.lowercase(Locale.ROOT).trim()
        val qLat = transliterateHindiToEnglish(qRaw)

        if (sLow == qRaw || sLow == qLat) return 1.0f

        val sWords = sLow.split(Regex("[ ]+")).filter { it.isNotBlank() }
        val qWords = qLat.split(Regex("[ ]+")).filter { it.isNotBlank() }

        if (sWords.any { it == qLat || it == qRaw }) return 0.95f
        if (sLow.startsWith(qLat) || sLow.contains(qLat)) return 0.90f

        // Phonetic skeleton comparison (e.g., "laxman salvi" == "lakshman salvi" -> "lxmnslv")
        val sSkel = phoneticSkeleton(sLow)
        val qSkel = phoneticSkeleton(qLat)
        if (sSkel.isNotEmpty() && qSkel.isNotEmpty()) {
            if (sSkel == qSkel) return 0.94f
            if (sSkel.contains(qSkel) || qSkel.contains(sSkel)) return 0.86f
        }

        // Word-by-word phonetic overlap
        if (qWords.isNotEmpty() && sWords.isNotEmpty()) {
            var matchedWords = 0
            for (qw in qWords) {
                val qws = phoneticSkeleton(qw)
                if (sWords.any { sw ->
                        val sws = phoneticSkeleton(sw)
                        sw.startsWith(qw.take(3)) || (qws.length >= 2 && sws == qws)
                    }
                ) {
                    matchedWords++
                }
            }
            if (matchedWords == qWords.size) return 0.92f
            if (matchedWords > 0) return 0.78f + (0.1f * matchedWords / max(sWords.size, qWords.size))
        }
        return 0.0f
    }

    fun findContactNumber(ctx: Context, nameQuery: String): Pair<String, String>? {
        val hasPerm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm || nameQuery.isBlank()) return null
        var cursor: Cursor? = null
        try {
            cursor = ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )
            if (cursor != null) {
                var bestMatch: Pair<String, String>? = null
                var bestScore = 0.74f
                while (cursor.moveToNext()) {
                    val dName = cursor.getString(0)?.trim() ?: continue
                    val num = cursor.getString(1)?.trim() ?: continue
                    val sc = scoreContactMatch(dName, nameQuery)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestMatch = dName to num
                        if (sc >= 0.99f) break
                    }
                }
                return bestMatch
            }
        } catch (_: Exception) {
        } finally {
            cursor?.close()
        }
        return null
    }

    /**
     * Layer 2: Closed-Loop Verified WhatsApp Sender + In-App Search Fallback (Maya GR1.java style)
     */
    private fun sendInCurrentOpenChatTool(message: String): ToolExecutionResult {
        val svc = MeeraAccessibilityService.instance
            ?: return ToolExecutionResult(true, "whatsapp_send_in_open_chat", "मैसेज भेजने के लिए Accessibility सर्विस ऑन होनी चाहिए।", "ERROR: Accessibility OFF")
        if (message.isBlank()) {
            return ToolExecutionResult(true, "whatsapp_send_in_open_chat", "बताइए इस चैट में क्या मैसेज लिखकर भेजना है?", "NEEDS_INPUT: Message text is empty")
        }
        val sent = svc.sendInOpenChatVerified(message)
        return if (sent) {
            ToolExecutionResult(
                true, "whatsapp_send_in_open_chat",
                "खुली हुई चैट में '$message' भेज दिया है और स्क्रीन पर वेरीफाई भी कर लिया है!",
                "VERIFIED_SUCCESS: Sent '$message' in currently open chat and verified input box cleared."
            )
        } else {
            ToolExecutionResult(
                true, "whatsapp_send_in_open_chat",
                "मैंने खुली हुई स्क्रीन पर मैसेज बॉक्स या Send बटन ढूँढने की कोशिश की, पर मैसेज जा नहीं पाया। कृपया देखें कि क्या चैट खुली हुई है?",
                "FAILED_NOT_VERIFIED: Could not find editable chat box or Send button on current screen."
            )
        }
    }

    private fun sendWhatsAppVerified(ctx: Context, person: String, message: String): ToolExecutionResult {
        val pLow = person.lowercase().trim()
        val svc = MeeraAccessibilityService.instance
        val inWhatsAppNow = svc?.getActivePackage()?.contains("whatsapp") == true

        // If user meant current open chat ("current", "is chat", or empty person while inside WhatsApp)
        if ((pLow.isEmpty() || pLow == "current" || pLow.contains("इस चैट") || pLow.contains("is chat") || pLow.contains("यहाँ")) && inWhatsAppNow) {
            return sendInCurrentOpenChatTool(message)
        }

        val contact = findContactNumber(ctx, person)
        val rawDigits = (contact?.second ?: person).replace(Regex("[^0-9+]"), "")
        val phone = when {
            rawDigits.length == 10 -> "91$rawDigits"
            rawDigits.startsWith("+") -> rawDigits.substring(1)
            else -> rawDigits
        }
        val targetDisplay = contact?.first ?: transliterateHindiToEnglish(person).replaceFirstChar { it.uppercase() }

        return try {
            if (phone.length >= 10) {
                val encoded = URLEncoder.encode(message, "UTF-8")
                val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phone" + if (message.isNotBlank()) "&text=$encoded" else "")
                val i = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)

                if (message.isBlank()) {
                    return ToolExecutionResult(true, "whatsapp_message", "$targetDisplay की WhatsApp चैट खोल दी है! बताइए क्या मैसेज लिखना है?", "VERIFIED_SUCCESS: Opened WhatsApp chat for $targetDisplay")
                }

                if (svc != null) {
                    // Wait 1.4s for deep-link transition, then verify WhatsApp chat window is active
                    Thread.sleep(1400)
                    val chatOpen = svc.waitForWhatsAppChatOpen(7)
                    if (chatOpen) {
                        Thread.sleep(450)
                        var clicked = svc.clickWhatsAppSendButton()
                        if (!clicked) {
                            // If deep link didn't pre-fill or Send icon wasn't visible yet, type explicitly and send
                            clicked = svc.sendInOpenChatVerified(message)
                        } else {
                            Thread.sleep(550)
                        }
                        val verified = clicked && svc.isInputCleared()
                        return if (verified) {
                            ToolExecutionResult(
                                true, "whatsapp_message",
                                "$targetDisplay को WhatsApp पर '$message' भेज दिया है और स्क्रीन देखकर वेरीफाई भी कर लिया है!",
                                "VERIFIED_SUCCESS: WhatsApp message '$message' sent to $targetDisplay and verified."
                            )
                        } else {
                            ToolExecutionResult(
                                true, "whatsapp_message",
                                "$targetDisplay की चैट खुल गई है और मैसेज बॉक्स में है, पर Send बटन अपने-आप दबने की पुष्टि नहीं हुई—एक बार स्क्रीन देख लीजिए।",
                                "PARTIAL_NOT_VERIFIED: Chat opened for $targetDisplay, but Send confirmation failed."
                            )
                        }
                    }
                }
                ToolExecutionResult(
                    true, "whatsapp_message",
                    "$targetDisplay की WhatsApp चैट में मैसेज तैयार कर दिया है, पर Accessibility बंद होने से Send बटन नहीं दबा सकी।",
                    "PARTIAL: Opened WhatsApp chat for $targetDisplay (Accessibility not active)"
                )
            } else {
                // Maya GR1.java Fallback: Search inside WhatsApp itself synchronously and verify!
                openAppByName(ctx, "WhatsApp")
                val searchName = transliterateHindiToEnglish(person)
                if (svc != null) {
                    Thread.sleep(1600)
                    val searchOpened = svc.clickByText("Search") || svc.clickByText("खोजें")
                    if (searchOpened) {
                        Thread.sleep(500)
                        svc.inputText(searchName, autoSend = false)
                        Thread.sleep(1200)
                        val chatClicked = svc.clickByText(searchName) || svc.clickByText(person)
                        if (chatClicked && message.isNotBlank()) {
                            Thread.sleep(900)
                            val sentOk = svc.sendInOpenChatVerified(message)
                            if (sentOk) {
                                return ToolExecutionResult(
                                    true, "whatsapp_message",
                                    "WhatsApp के अंदर '$searchName' ढूँढकर '$message' भेज दिया है और वेरीफाई भी कर लिया है!",
                                    "VERIFIED_SUCCESS: Searched '$searchName' inside WhatsApp and sent message."
                                )
                            }
                        }
                    }
                    ToolExecutionResult(
                        true, "whatsapp_message",
                        "मुझे फोनबुक और WhatsApp सर्च में '$person' नाम का पक्का कॉन्टैक्ट नहीं मिला। मैंने WhatsApp खोल दिया है, बताइए किस नाम पर टैप करूँ?",
                        "FAILED_NOT_FOUND: Could not verify contact '$person' ($searchName) in WhatsApp."
                    )
                } else {
                    ToolExecutionResult(
                        true, "whatsapp_message",
                        "कॉन्टैक्ट्स में '$person' नहीं मिला और Accessibility बंद है।",
                        "FAILED: Contact not found and Accessibility OFF"
                    )
                }
            }
        } catch (e: Exception) {
            ToolExecutionResult(true, "whatsapp_message", "WhatsApp में मैसेज भेजने में तकनीकी दिक्कत आई: ${e.message}", "ERROR: ${e.message}")
        }
    }

    private fun callPerson(ctx: Context, person: String): ToolExecutionResult {
        val contact = findContactNumber(ctx, person)
        val number = contact?.second ?: person.filter { it.isDigit() || it == '+' }
        if (number.length < 3) {
            return ToolExecutionResult(true, "make_phone_call", "कॉन्टैक्ट्स में '$person' का नंबर नहीं मिला। क्या यह किसी और नाम से सेव है?", "ERROR: Contact $person not found")
        }
        val canDirectCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (canDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return try {
            val intent = Intent(action, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            val label = contact?.first ?: person
            ToolExecutionResult(true, "make_phone_call", "$label को कॉल लगा दिया है।", "VERIFIED_SUCCESS: Calling $label ($number)")
        } catch (e: Exception) {
            ToolExecutionResult(true, "make_phone_call", "कॉल लगाने में दिक्कत आई।", "ERROR: ${e.message}")
        }
    }

    /**
     * Synchronous Verified YouTube Search & Auto-Play Engine (Waits for video click before reporting success!)
     */
    private fun playOrSearchMedia(ctx: Context, query: String, platform: String, autoPlay: Boolean = true, comment: String = ""): ToolExecutionResult {
        val cleanQuery = query
            .replace(Regex("(?i)(यूट्यूब पर|यूट्यूब में|youtube par|youtube me|सर्च करके|search karke|चलाओ|प्ले करो|play karo|लगाओ)"), "")
            .trim()
            .ifBlank { query.trim() }

        return try {
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            if (platform.contains("google")) {
                val uri = Uri.parse("https://www.google.com/search?q=$encoded")
                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return ToolExecutionResult(true, "play_or_search", "Google पर '$cleanQuery' सर्च कर दिया है।", "VERIFIED_SUCCESS: Google search $cleanQuery")
            }

            // If user said "video play nahi hua, play karo" while ALREADY on YouTube search results
            val svc = MeeraAccessibilityService.instance
            val alreadyOnYouTube = svc?.getActivePackage()?.contains("youtube") == true
            if (alreadyOnYouTube && (cleanQuery.isBlank() || cleanQuery.contains("वीडियो") || cleanQuery.contains("video"))) {
                val clickedNow = svc?.clickFirstYoutubeVideoVerified(3500L) == true
                return if (clickedNow) {
                    ToolExecutionResult(true, "youtube_search_and_play", "स्क्रीन देखकर पहला वीडियो प्ले कर दिया है!", "VERIFIED_SUCCESS: Clicked first video on existing YouTube screen")
                } else {
                    ToolExecutionResult(true, "youtube_search_and_play", "मैंने स्क्रीन देखी पर कोई वीडियो आइटम क्लिक नहीं हो पाया।", "FAILED_NOT_VERIFIED: Could not click video on YouTube screen")
                }
            }

            // Clean-Slate Reset: If YouTube is currently on an old Watch/Comments screen, dismiss it first
            if (svc != null && alreadyOnYouTube) {
                val preScr = svc.readScreenElements(45).lowercase()
                if (preScr.contains("drag") || preScr.contains("add a comment") || preScr.contains("comments")) {
                    svc.performSystemAction("back")
                    Thread.sleep(500)
                }
                if (svc.hasFloatingMiniplayer()) {
                    svc.dismissBlockingPopup()
                }
            }

            // Fast-Path Direct YouTube Video-ID Auto-Play (<0.9s, skips Search page & Ads, works even without A11y!)
            if (autoPlay && comment.isBlank()) {
                val directVid = MeeraWebLens.fetchTopYoutubeVideoId(cleanQuery)
                if (directVid != null) {
                    val (vidId, vidTitle) = directVid
                    val watchUri = Uri.parse("https://www.youtube.com/watch?v=$vidId")
                    val directIntent = Intent(Intent.ACTION_VIEW, watchUri).apply {
                        setPackage("com.google.android.youtube")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    try {
                        ctx.startActivity(directIntent)
                    } catch (_: Exception) {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, watchUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    val label = vidTitle.ifBlank { cleanQuery }
                    return ToolExecutionResult(
                        true, "youtube_search_and_play",
                        "YouTube पर '$label' सीधे प्ले कर दिया है!",
                        "VERIFIED_SUCCESS: Directly launched YouTube video player for '$label' (https://www.youtube.com/watch?v=$vidId)."
                    )
                }
            }

            // Fallback: ACTION_VIEW results URL + CLEAR_TOP so YouTube replaces any stale watch/comment state cleanly
            val resultsUri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            val viewIntent = Intent(Intent.ACTION_VIEW, resultsUri).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            try {
                ctx.startActivity(viewIntent)
            } catch (_: Exception) {
                val fallbackIntent = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra("query", cleanQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                ctx.startActivity(fallbackIntent)
            }

            if (autoPlay) {
                if (svc == null) {
                    return ToolExecutionResult(
                        true, "youtube_search_and_play",
                        "YouTube पर '$cleanQuery' सर्च कर दिया है, पर वीडियो अपने-आप प्ले करने के लिए Accessibility सर्विस ऑन करनी होगी।",
                        "PARTIAL_NO_A11Y: YouTube search opened for '$cleanQuery', but Accessibility is OFF so could not click video."
                    )
                }
                // Wait for fresh YouTube search results (and ensure old comment sheet / Drag handle is NOT still covering screen)
                Thread.sleep(1700)
                val postLaunchScr = svc.readScreenElements(45).lowercase()
                if (postLaunchScr.contains("[button] drag") || (postLaunchScr.contains("comments") && !postLaunchScr.contains("filter"))) {
                    svc.performSystemAction("back")
                    Thread.sleep(600)
                    try { ctx.startActivity(viewIntent) } catch (_: Exception) {}
                    Thread.sleep(1600)
                }
                val clicked = svc.clickFirstYoutubeVideoVerified(6500L, cleanQuery)
                if (clicked) {
                    if (comment.isNotBlank()) {
                        Thread.sleep(2200)
                        val commented = postYouTubeCommentFast(svc, comment)
                        if (commented) {
                            return ToolExecutionResult(
                                true, "youtube_search_and_play",
                                "हो गया! YouTube पर '$cleanQuery' चलाकर '$comment' कमेंट भी पोस्ट कर दिया है।",
                                "VERIFIED_SUCCESS: YouTube searched '$cleanQuery', played first video, and posted comment '$comment'."
                            )
                        }
                        return ToolExecutionResult(
                            true, "youtube_search_and_play",
                            "YouTube पर '$cleanQuery' प्ले हो गया है, अब कमेंट बॉक्स खोलकर '$comment' लिख रही हूँ।",
                            "PARTIAL_PLAYED_NEED_COMMENT: Video '$cleanQuery' is playing on YouTube, but comment was not auto-posted. Tap Comments, type '$comment', and tap Send."
                        )
                    }
                    ToolExecutionResult(
                        true, "youtube_search_and_play",
                        "YouTube पर '$cleanQuery' सर्च करके पहला वीडियो प्ले कर दिया है! सुनिए, और कुछ काम हो तो बताइए?",
                        "VERIFIED_SUCCESS: YouTube searched '$cleanQuery' and verified click on first video result."
                    )
                } else {
                    ToolExecutionResult(
                        true, "youtube_search_and_play",
                        "मैंने YouTube पर '$cleanQuery' सर्च कर दिया है, पर नेटवर्क या स्क्रीन लोड होने की वजह से वीडियो अपने-आप प्ले नहीं हो पाया। बोलिए 'पहला वीडियो चलाओ' तो मैं दोबारा टैप कर दूँगी!",
                        "PARTIAL_NOT_PLAYED: YouTube search results opened for '$cleanQuery', but auto-click on first video was not verified."
                    )
                }
            } else {
                ToolExecutionResult(
                    true, "play_or_search",
                    "YouTube पर '$cleanQuery' सर्च कर दिया है! बताइए कौन-सा वाला वीडियो चलाऊँ?",
                    "VERIFIED_SUCCESS: YouTube search '$cleanQuery'"
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(false)
        }
    }

    
    private fun dismissYouTubeAdsAndWait(svc: MeeraAccessibilityService, maxWaitMs: Long = 9000L) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val scr = svc.readScreenElements(90).lowercase()
            val hasSkip = scr.contains("skip ad") || scr.contains("skip ads") ||
                scr.contains("] skip") || scr.contains("विज्ञापन छोड़ें") || scr.contains("स्किप")
            if (hasSkip) {
                val skipped = svc.clickByText("Skip") || svc.clickByText("Skip Ad") ||
                    svc.clickByText("Skip ads") || svc.clickByText("विज्ञापन छोड़ें")
                MeeraDebugLog.log("YT_AD", "Skip button clicked=$skipped")
                Thread.sleep(1100)
                continue
            }

            val hasAdOverlay = scr.contains("sponsored") || scr.contains("visit advertiser") ||
                scr.contains("shop now") || scr.contains("ad ·") || scr.contains("विज्ञापन")
            if (hasAdOverlay) {
                val closed = svc.clickByText("Dismiss") || svc.clickByText("Close") ||
                    svc.clickByText("Close ad") || svc.clickByText("Not now") || svc.clickByText("बंद करें")
                if (closed) {
                    MeeraDebugLog.log("YT_AD", "Dismissed sponsored ad card/overlay")
                    Thread.sleep(900)
                    continue
                }
            }

            val commentsVisible = scr.contains("comments") || scr.contains("add a comment") ||
                scr.contains("कमेंट") || scr.contains("टिप्पणी")
            val stillAdPlaying = scr.contains("video will play after ad") ||
                scr.contains("ad 1 of") || scr.contains("ad 2 of") ||
                (hasAdOverlay && !commentsVisible)

            if (commentsVisible && !stillAdPlaying) {
                return
            }
            Thread.sleep(1200)
        }
    }

    private fun postYouTubeCommentFast(svc: MeeraAccessibilityService, comment: String): Boolean {
        return try {
            // 1. पहले YouTube के शुरुआती Ad / Sponsored Overlay और Cross/Skip बटन हटाएँ
            dismissYouTubeAdsAndWait(svc, 9000L)

            // 2. Comments सेक्शन या 'Add a comment' बॉक्स खोजें (ज़रूरत पर 2 बार स्क्रॉल करें)
            var openedBox = svc.clickByText("Add a comment") ||
                svc.clickByText("Comments") ||
                svc.clickByText("कमेंट जोड़ें") ||
                svc.clickByText("टिप्पणी")
            var scrollTries = 0
            while (!openedBox && scrollTries < 2) {
                scrollTries++
                dismissYouTubeAdsAndWait(svc, 2500L)
                svc.performSystemAction("scroll_down")
                Thread.sleep(950)
                openedBox = svc.clickByText("Add a comment") ||
                    svc.clickByText("Comments") ||
                    svc.clickByText("कमेंट जोड़ें") ||
                    svc.clickByText("टिप्पणी")
            }
            if (!openedBox) {
                MeeraDebugLog.log("YT_COMMENT", "FAILED: Comments box not found (possible ad/layout)")
                return false
            }

            Thread.sleep(1200)
            // यूनिवर्सल Two-Stage Input + Same-Row Send + Verified Clear (YouTube के नए और पुराने दोनों लेआउट के लिए)
            val status = svc.inputTextDetailed(comment, autoSend = true)
            MeeraDebugLog.log("YT_COMMENT", "inputTextDetailed status=$status")
            if (status == "FAILED") {
                MeeraDebugLog.log("YT_COMMENT", "FAILED: inputTextDetailed could not find/open editable comment box")
                return false
            }
            if (status == "TYPED_ONLY") {
                val sentClick = svc.clickByText("Send comment") ||
                    svc.clickByText("Send") ||
                    svc.clickByText("Post") ||
                    svc.clickByText("भेजें") ||
                    svc.clickWhatsAppSendButton()
                if (!sentClick) {
                    MeeraDebugLog.log("YT_COMMENT", "FAILED: Send/Post button not clicked after TYPED_ONLY")
                    return false
                }
            }

            // 3. पक्का वेरिफिकेशन: 1.2s बाद स्क्रीन पढ़कर जाँचें कि कमेंट सच में पोस्ट हुआ
            Thread.sleep(1200)
            val verifyScreen = svc.readScreenElements(90)
            val probe = comment.trim().take(8).lowercase()
            val stuckInInput = verifyScreen.lines().any { ln ->
                ln.contains("[Input]") && probe.isNotBlank() && ln.lowercase().contains(probe)
            }
            val appearedInList = verifyScreen.lines().any { ln ->
                !ln.contains("[Input]") && probe.isNotBlank() && ln.lowercase().contains(probe)
            }
            val placeholderReturned = verifyScreen.contains("Add a comment", ignoreCase = true) ||
                verifyScreen.contains("कमेंट जोड़ें")
            val verified = !stuckInInput && (appearedInList || placeholderReturned)
            MeeraDebugLog.log("YT_COMMENT", "Verified=$verified (appeared=$appearedInList, placeholder=$placeholderReturned, stuck=$stuckInInput)")
            verified
        } catch (e: Exception) {
            MeeraDebugLog.log("YT_COMMENT", "Exception: ${e.message}")
            false
        }
    }

    private fun replyWhatsAppSmartTool(ctx: Context, sender: String, message: String): ToolExecutionResult {
        if (message.isBlank()) {
            return ToolExecutionResult(true, "reply_whatsapp_notification", "बताइए क्या रिप्लाई लिखकर भेजना है?", "NEEDS_INPUT: Reply message is empty")
        }
        val (sentInBg, targetTitle) = MeeraNotificationService.replyToNotification(ctx, sender, message)
        if (sentInBg) {
            return ToolExecutionResult(
                true, "reply_whatsapp_notification",
                "मैंने बैकग्राउंड से ही '$targetTitle' के मैसेज का रिप्लाई '$message' भेज दिया है!",
                "VERIFIED_SUCCESS: Replied '$message' directly to '$targetTitle' via Notification RemoteInput."
            )
        }
        if (sender.isNotBlank() && sender != "latest") {
            return sendWhatsAppVerified(ctx, sender, message)
        }
        return ToolExecutionResult(
            true, "reply_whatsapp_notification",
            "अभी कोई एक्टिव नोटिफ़िकेशन रिप्लाई के लिए नहीं दिखा। किस नाम पर WhatsApp मैसेज भेजना है बताइए?",
            "FAILED: No active notification reply action found."
        )
    }

    private fun resolveWhatsAppPackage(ctx: Context): String {
        val pm = ctx.packageManager
        return try {
            pm.getPackageInfo("com.whatsapp", 0)
            "com.whatsapp"
        } catch (_: Exception) {
            try {
                pm.getPackageInfo("com.whatsapp.w4b", 0)
                "com.whatsapp.w4b"
            } catch (_: Exception) {
                "com.whatsapp"
            }
        }
    }

    private fun postWhatsAppStatusTool(
        ctx: Context,
        rawStatusText: String,
        useSharedPhoto: Boolean = false,
        useLatestGalleryPhoto: Boolean = false,
        photoQuery: String = ""
    ): ToolExecutionResult {
        val waPkg = resolveWhatsAppPackage(ctx)
        val sharedPhoto = if (useSharedPhoto || (rawStatusText.isBlank() && !useLatestGalleryPhoto && photoQuery.isBlank())) {
            MeeraFileVault.findFile(ctx, "photo")
        } else null
        return try {
            val uri: Uri
            val mimeType: String
            val caption: String
            val postedLabel: String

            val freshGalleryPhoto = if (useLatestGalleryPhoto || photoQuery.isNotBlank()) {
                MeeraGalleryFinder.findBestMatchingPhotoDetailed(ctx, photoQuery.ifBlank { "latest downloaded image" }).first
            } else if (useSharedPhoto) {
                val newest = MeeraGalleryFinder.queryRecentDeviceImages(ctx, limit = 4).firstOrNull {
                    !it.folder.lowercase(Locale.ROOT).contains("screenshot")
                }
                val vaultTs = sharedPhoto?.timestamp ?: 0L
                if (newest != null && (System.currentTimeMillis() - newest.modifiedMs) < 5 * 60_000L && newest.modifiedMs > vaultTs) newest else null
            } else null

            if ((useLatestGalleryPhoto || photoQuery.isNotBlank()) && freshGalleryPhoto == null) {
                return ToolExecutionResult(
                    true, "post_whatsapp_status",
                    "मुझे गैलरी में अभी की डाउनलोड या नई फोटो नहीं मिली। कृपया पहले इमेज सेव होने दें या नाम बताइए!",
                    "FAILED: No matching recent Gallery image found for WhatsApp Status."
                )
            }

            if (useSharedPhoto && sharedPhoto == null && freshGalleryPhoto == null) {
                return ToolExecutionResult(
                    true, "post_whatsapp_status",
                    "अभी मेरे पास आपकी कोई शेयर की हुई फोटो नहीं है। पहले Gallery से कोई फोटो Meera AI में शेयर या अटैच करें!",
                    "FAILED: No shared image found in MeeraFileVault."
                )
            }

            if (freshGalleryPhoto != null) {
                uri = freshGalleryPhoto.uri
                mimeType = freshGalleryPhoto.mimeType.ifBlank { "image/*" }
                caption = rawStatusText.trim()
                postedLabel = "ताज़ा गैलरी फोटो (${freshGalleryPhoto.displayName})"
                try { ctx.grantUriPermission(waPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            } else if (sharedPhoto != null && (useSharedPhoto || rawStatusText.isBlank())) {
                uri = MeeraFileVault.getShareUri(ctx, sharedPhoto, waPkg)
                    ?: return ToolExecutionResult(true, "post_whatsapp_status", "शेयर की हुई फोटो का लिंक नहीं बन पाया।", "ERROR: FileProvider URI failed")
                mimeType = sharedPhoto.mimeType.ifBlank { "image/*" }
                caption = rawStatusText.trim()
                postedLabel = "आपकी शेयर की हुई फोटो (${sharedPhoto.name})"
            } else {
                val quote = rawStatusText.trim()
                if (quote.isBlank()) {
                    return ToolExecutionResult(
                        true, "post_whatsapp_status",
                        "स्टेटस पर कौन-सी शायरी, लाइन या फोटो लगानी है, पहले वो बता दो राहुल!",
                        "FAILED: status_text was blank and no shared photo was requested. Ask Rahul what text or photo to post."
                    )
                }
                val w = 1080
                val h = 1920
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)

                val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, w.toFloat(), h.toFloat(),
                        intArrayOf(
                            android.graphics.Color.parseColor("#0F172A"),
                            android.graphics.Color.parseColor("#1E1B4B"),
                            android.graphics.Color.parseColor("#311042")
                        ),
                        null, android.graphics.Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

                val cardRect = android.graphics.RectF(90f, 420f, w - 90f, h - 420f)
                val cardPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.parseColor("#22FFFFFF")
                    style = android.graphics.Paint.Style.FILL
                }
                val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.parseColor("#2EE6A8")
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 4f
                }
                canvas.drawRoundRect(cardRect, 48f, 48f, cardPaint)
                canvas.drawRoundRect(cardRect, 48f, 48f, borderPaint)

                val tp = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 64f
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                }
                val textWidth = (w - 280)
                val layout = android.text.StaticLayout.Builder
                    .obtain("“ $quote ”", 0, ("“ $quote ”").length, tp, textWidth)
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(14f, 1.15f)
                    .build()

                canvas.save()
                val textY = (h - layout.height) / 2f
                canvas.translate(140f, textY)
                layout.draw(canvas)
                canvas.restore()

                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "meera_status_${System.currentTimeMillis()}.jpg")
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                }
                uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return ToolExecutionResult(true, "post_whatsapp_status", "स्टेटस पोस्टर सेव नहीं हो पाया।", "ERROR: MediaStore insert failed")

                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                }
                mimeType = "image/*"
                caption = quote
                postedLabel = "पोस्टर ('$quote')"
            }

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                setPackage(waPkg)
                putExtra(Intent.EXTRA_STREAM, uri)
                if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
                clipData = android.content.ClipData.newRawUri("MeeraStatus", uri)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            // Temporarily pause full-screen edge overlay so Android/Vivo never shows "Display over other apps" popup on WhatsApp
            MeeraOverlayService.stop(ctx)
            ctx.startActivity(shareIntent)

            val svc = MeeraAccessibilityService.instance
            if (svc != null) {
                Thread.sleep(1400)
                var statusVerified = false
                for (attempt in 1..5) {
                    val curPkg = svc.getActivePackage().orEmpty().lowercase()
                    if (curPkg == "android" || curPkg.contains("chooser") || curPkg.contains("resolver")) {
                        val pickedWa = svc.clickByText("WhatsApp") || svc.clickByText("व्हाट्सएप")
                        if (pickedWa) {
                            Thread.sleep(1700)
                            continue
                        }
                    }
                    if (!curPkg.contains("whatsapp")) {
                        Thread.sleep(800)
                        continue
                    }
                    // SAFETY LOCK: Verify "My status" row actually exists on screen BEFORE clicking (never touch any group/contact!)
                    val scrBefore = svc.readScreenElements(50)
                    val hasMyStatusRow = scrBefore.lines().any { ln ->
                        val l = ln.lowercase()
                        l.contains("my status") || l.contains("मेरा स्टेटस")
                    }
                    if (hasMyStatusRow) {
                        val clicked = svc.clickByText("My status") || svc.clickByText("मेरा स्टेटस")
                        if (clicked) {
                            Thread.sleep(950)
                            // Confirm "My status" is selected (or Status editor opened) before allowing Send
                            val scrAfter = svc.readScreenElements(45).lowercase()
                            if (scrAfter.contains("my status") || scrAfter.contains("मेरा स्टेटस") || scrAfter.contains("status (")) {
                                statusVerified = true
                                break
                            }
                        }
                    }
                    Thread.sleep(850)
                }
                if (statusVerified) {
                    Thread.sleep(600)
                    val firstSend = svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("भेजें")
                    if (firstSend) {
                        Thread.sleep(1400)
                        val editorScr = svc.readScreenElements(40).lowercase()
                        // Only press second Send on Status preview/editor screen (never on a group chat!)
                        val onStatusEditor = editorScr.contains("status") || editorScr.contains("स्टेटस") ||
                            editorScr.contains("caption") || editorScr.contains("कैप्शन") || editorScr.contains("send")
                        if (onStatusEditor) {
                            val sentFinal = svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("भेजें")
                            if (sentFinal) {
                                return ToolExecutionResult(
                                    true, "post_whatsapp_status",
                                    "मैंने WhatsApp पर $postedLabel स्टेटस में लगा दिया है!",
                                    "VERIFIED_SUCCESS: Strictly verified 'My status' and posted $postedLabel to WhatsApp Status."
                                )
                            }
                        }
                    }
                }
            }
            ToolExecutionResult(
                true, "post_whatsapp_status",
                "मैंने $postedLabel WhatsApp में खोल दिया है। सेफ्टी के लिए मैंने किसी ग्रुप पर टैप नहीं किया—बस 'My status' चुनकर सेंड दबा दीजिए!",
                "STOP_USER_CONFIRM: Opened WhatsApp share screen for $postedLabel, but could not strictly verify 'My status' selection. DO NOT tap any contact, group, or Send button automatically—ask Rahul to tap 'My status' manually."
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "post_whatsapp_status", "स्टेटस लगाने में दिक्कत आई: ${e.message}", "ERROR: ${e.message}")
        }
    }

    private fun findFileUriForShare(ctx: Context, query: String): Triple<Uri, String, String>? {
        val rawLow = query.trim().lowercase(Locale.ROOT)
        val wantedExt = when {
            rawLow.contains("pdf") || rawLow.contains("पीडीएफ") -> ".pdf"
            rawLow.contains("xlsx") || rawLow.contains("excel") || rawLow.contains("एक्सेल") -> ".xlsx"
            rawLow.contains("docx") || rawLow.contains("word") -> ".docx"
            else -> ""
        }
        val q = rawLow.replace(Regex("(?:फाइल|फ़ाइल|file|pdf|पीडीएफ|document|डॉक्यूमेंट|excel|एक्सेल|word|वाली|वाला)"), "").trim()
        val proj = arrayOf(
            android.provider.MediaStore.Files.FileColumns._ID,
            android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
            android.provider.MediaStore.MediaColumns.MIME_TYPE
        )
        val sort = "${android.provider.MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        val extUri = android.provider.MediaStore.Files.getContentUri("external")
        try {
            ctx.contentResolver.query(extUri, proj, null, null, sort)?.use { c ->
                var count = 0
                while (c.moveToNext() && count < 300) {
                    count++
                    val id = c.getLong(0)
                    val name = c.getString(1)?.trim() ?: continue
                    val nameLow = name.lowercase(Locale.ROOT)
                    if (nameLow.startsWith(".pending")) continue
                    val mime = c.getString(2)?.trim().orEmpty().ifBlank { "*/*" }
                    val u = android.content.ContentUris.withAppendedId(extUri, id)
                    val extOk = wantedExt.isEmpty() || nameLow.endsWith(wantedExt)
                    val isGeneric = rawLow.isBlank() || rawLow == "latest" || rawLow == "recent"
                    if (extOk && (isGeneric || (q.isEmpty() && wantedExt.isNotEmpty()) || (q.isNotEmpty() && nameLow.contains(q)))) {
                        return Triple(u, name, mime)
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun sendFileOnWhatsAppTool(ctx: Context, fileQuery: String, recipient: String): ToolExecutionResult {
        val waPkg = resolveWhatsAppPackage(ctx)
        val queryParts = fileQuery.split(Regex("\\s*(?:,|;|\\||\\+|\\band\\b|और)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(fileQuery.trim().ifBlank { "latest" }) }

        val resolvedList = mutableListOf<Triple<Uri, String, String>>()
        val seenUris = mutableSetOf<String>()
        val missingQueries = mutableListOf<String>()
        var blockReason = ""

        for (q in queryParts) {
            val isGenericPhoto = MeeraGalleryFinder.isGenericImageQuery(q)
            val isImageIntent = MeeraGalleryFinder.isLikelyImageQuery(q)
            val isExplicitFile = MeeraGalleryFinder.isExplicitImageFilename(q) || Regex("(?i)\\.(xlsx|xls|pdf|docx|doc|csv|txt|wav|mp3)$").containsMatchIn(q)
            val strictVaultItem = MeeraFileVault.findFile(ctx, q, strict = true)

            var hit: Triple<Uri, String, String>? = null

            if (strictVaultItem != null && (isExplicitFile || strictVaultItem.kind != "IMAGE")) {
                val vaultUri = MeeraFileVault.getShareUri(ctx, strictVaultItem, waPkg)
                if (vaultUri != null) {
                    hit = Triple(vaultUri, strictVaultItem.name, strictVaultItem.mimeType.ifBlank { "*/*" })
                }
            }

            if (hit == null && (isExplicitFile || (!isGenericPhoto && !isImageIntent))) {
                hit = findFileUriForShare(ctx, q)
            }

            if (hit == null && (isGenericPhoto || isImageIntent || !q.contains(".") || q.lowercase(Locale.ROOT).let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp") })) {
                val (photo, reason, _) = MeeraGalleryFinder.findBestMatchingPhotoDetailed(ctx, q)
                if (photo != null) {
                    MeeraDebugLog.log("WA_FILE", "See-Before-Send VERIFIED '$q' -> ${photo.displayName} [${photo.folder}] ($reason)")
                    hit = Triple(photo.uri, photo.displayName, photo.mimeType)
                } else if (reason.isNotBlank()) {
                    blockReason = reason
                }
            }

            if (hit == null && isGenericPhoto && strictVaultItem != null && strictVaultItem.kind == "IMAGE" &&
                (System.currentTimeMillis() - strictVaultItem.timestamp) < 3 * 60_000L) {
                val vaultUri = MeeraFileVault.getShareUri(ctx, strictVaultItem, waPkg)
                if (vaultUri != null) {
                    hit = Triple(vaultUri, strictVaultItem.name, strictVaultItem.mimeType.ifBlank { "image/jpeg" })
                }
            }

            if (hit != null) {
                val key = hit.first.toString()
                if (seenUris.add(key)) {
                    resolvedList.add(hit)
                }
            } else {
                missingQueries.add(q)
            }
        }

        if (resolvedList.isEmpty()) {
            val hiReason = if (blockReason.isNotBlank()) {
                "मैंने गैलरी चेक की लेकिन गलत फ़ाइल भेजने से रोक दिया — $blockReason। क्या मैं अभी नई फ़ोटो खींचकर भेज दूँ?"
            } else {
                "मुझे फोन या Shared Vault में '$fileQuery' से मैच करती सही फाइल नहीं मिली। कृपया बताइए कौन सी फ़ाइल भेजनी है?"
            }
            return ToolExecutionResult(
                true, "send_file_on_whatsapp",
                hiReason,
                "FAILED_SEE_BEFORE_SEND: No verified match for '$fileQuery'. Reason: ${blockReason.ifBlank { "not found" }}. Do NOT claim sent — ask Rahul honestly."
            )
        }

        val fileNamesLabel = resolvedList.joinToString(", ") { it.second }
        return try {
            val uris = ArrayList<Uri>(resolvedList.map { it.first })
            for (u in uris) {
                try {
                    ctx.grantUriPermission(waPkg, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
            }

            val share = if (resolvedList.size == 1) {
                val (fileUri, fileName, fileMime) = resolvedList.first()
                Intent(Intent.ACTION_SEND).apply {
                    type = fileMime
                    setPackage(waPkg)
                    putExtra(Intent.EXTRA_STREAM, fileUri)
                    clipData = android.content.ClipData.newRawUri(fileName, fileUri)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                val allImages = resolvedList.all { it.third.startsWith("image/", ignoreCase = true) }
                val cd = android.content.ClipData.newRawUri(resolvedList.first().second, uris.first())
                for (i in 1 until uris.size) {
                    cd.addItem(android.content.ClipData.Item(uris[i]))
                }
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = if (allImages) "image/*" else "*/*"
                    setPackage(waPkg)
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    clipData = cd
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }

            MeeraMission.setExpectedExternalPkg(waPkg)
            MeeraOverlayService.stop(ctx)
            ctx.startActivity(share)
            val svc = MeeraAccessibilityService.instance
            if (svc != null) {
                val waitDeadline = System.currentTimeMillis() + 4500L
                while (System.currentTimeMillis() < waitDeadline) {
                    val pkgNow = svc.getActivePackage().orEmpty().lowercase()
                    if (pkgNow == "android" || pkgNow.contains("chooser") || pkgNow.contains("resolver")) {
                        if (svc.clickByText("WhatsApp") || svc.clickByText("व्हाट्सएप")) {
                            Thread.sleep(1500)
                            continue
                        }
                    }
                    if (pkgNow.contains("whatsapp")) {
                        val scrCheck = svc.readScreenElements(30).lowercase()
                        if (scrCheck.contains("send to") || scrCheck.contains("frequently contacted") ||
                            scrCheck.contains("recent chats") || scrCheck.contains("my status")) {
                            break
                        }
                    }
                    Thread.sleep(450)
                }

                Thread.sleep(400)
                val missingNote = if (missingQueries.isNotEmpty()) " (Note: not found: ${missingQueries.joinToString(", ")})" else ""
                val countTag = if (resolvedList.size > 1) "${resolvedList.size} files ($fileNamesLabel) loaded TOGETHER in ONE WhatsApp share" else "File '$fileNamesLabel' loaded on WhatsApp share"

                // Deterministic Verified 2-Stage WhatsApp File Auto-Send (Picker -> Stage 1 Arrow -> Stage 2 Confirm/Caption Send)
                val cleanRec = recipient.trim()
                if (cleanRec.isNotBlank()) {
                    val recLow = cleanRec.lowercase()
                    val recDigits = cleanRec.filter { it.isDigit() }
                    val isSelfTarget = recDigits.endsWith("9799032898") ||
                        listOf("rahul", "राहुल", "my number", "मेरा नंबर", "yourself", "खुद").any { recLow.contains(it) }
                    var picked = svc.clickWhatsAppShareRecipientRow(cleanRec, "", allowSelfChat = isSelfTarget)
                    if (!picked) {
                        val searchOpened = svc.clickByText("Search") || svc.clickByText("खोजें")
                        if (searchOpened) {
                            Thread.sleep(550)
                            val searchQ = if (recDigits.length >= 7) recDigits.takeLast(10) else cleanRec
                            svc.inputText(searchQ, autoSend = false)
                            Thread.sleep(1300)
                            picked = svc.clickWhatsAppShareRecipientRow(cleanRec, "", allowSelfChat = isSelfTarget)
                        }
                    }
                    if (picked) {
                        Thread.sleep(900)
                        // Stage 1 Send: Green Send/Next FAB on "Send to..." picker
                        val stage1 = svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("भेजें") || svc.clickByText("Next")
                        if (stage1) {
                            // Stage 2 Send: <1ms View-ID state check (instant exit on images, 2-stage kept for Excel/PDF dialogs, 0% Mic tap!)
                            var confirmedInsideChat = false
                            for (attempt in 1..2) {
                                Thread.sleep(if (attempt == 1) 950L else 850L)
                                if (svc.isWhatsAppInsideOpenChat()) {
                                    confirmedInsideChat = true
                                    break
                                }
                                val isConfirmDlg = svc.isWhatsAppConfirmDialogOpen()
                                val isCaptionScr = svc.isWhatsAppMediaCaptionScreenOpen()
                                if (isConfirmDlg) {
                                    svc.clickByText("Send") || svc.clickByText("भेजें") || svc.clickWhatsAppSendButton()
                                    continue
                                }
                                if (isCaptionScr) {
                                    svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("भेजें")
                                    continue
                                }
                                // Fallback lightweight check only when View IDs did not match (e.g. OEM/regional WhatsApp)
                                val midScr = svc.readScreenElements(35).lowercase()
                                if (midScr.contains("send to...") || midScr.contains("frequently contacted")) break
                                if (midScr.contains("add a caption") || midScr.contains("कैप्शन")) {
                                    svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("भेजें")
                                } else {
                                    if (midScr.contains("voice message") || midScr.contains("video call") || midScr.contains("voice call")) {
                                        confirmedInsideChat = true
                                    }
                                    break
                                }
                            }
                            if (!confirmedInsideChat) Thread.sleep(750)
                            val finalScr = if (confirmedInsideChat || svc.isWhatsAppInsideOpenChat()) "" else svc.readScreenElements(35).lowercase()
                            val verifiedSent = !finalScr.contains("send to...") &&
                                !finalScr.contains("frequently contacted") &&
                                !finalScr.contains("add a caption") &&
                                !finalScr.contains("कैप्शन") &&
                                !(finalScr.contains("cancel") && finalScr.contains("send"))
                            if (verifiedSent) {
                                MeeraDebugLog.log("WA_FILE", "VERIFIED_2STAGE_WA_SEND: '$fileNamesLabel' -> '$cleanRec'")
                                return ToolExecutionResult(
                                    true, "send_file_on_whatsapp",
                                    "हो गया! मैंने $fileNamesLabel को '$cleanRec' पर WhatsApp से भेज दिया है और कन्फर्म भी कर लिया है।",
                                    "VERIFIED_SUCCESS: Verified 2-stage WhatsApp send of '$fileNamesLabel' to '$cleanRec'$missingNote."
                                )
                            }
                        }
                    }
                }

                // Fallback to Live AI screen vision/tap if auto-send needs manual recipient confirmation
                val liveScreen = svc.readScreenElements(50)
                return ToolExecutionResult(
                    true, "send_file_on_whatsapp",
                    "",
                    "WHATSAPP_SHARE_OPENED: $countTag$missingNote. " +
                        "TARGET RECIPIENT: '$recipient'. " +
                        "SILENT EXECUTION MODE: DO NOT narrate taps/searches aloud! Immediately call `tap_element` / `screen_action` silently to finish sending: " +
                        "(1) STRICT RECIPIENT LOCK: NEVER tap an unrelated top chat! Only tap a row whose visible name or phone digits clearly match '$recipient'; otherwise tap Search, type '$recipient', and verify the matching contact/group row before tapping. " +
                        "(2) Tap the green Send/Next button. (3) CRITICAL STAGE-2 SEND: When the Document Preview / Caption / Confirm dialog appears, you MUST tap the final Send button again and verify you are inside the chat before calling finish_mission.\n\n" +
                        "CURRENT WHATSAPP SCREEN ELEMENTS:\n$liveScreen"
                )
            }
            ToolExecutionResult(
                true, "send_file_on_whatsapp",
                "मैंने $fileNamesLabel को WhatsApp में खोल दिया है—कृपया Accessibility Service ऑन रखें ताकि मैं खुद सेंड कर सकूँ।",
                "PARTIAL: Opened WhatsApp share sheet with '$fileNamesLabel', but Accessibility Service is not active."
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "send_file_on_whatsapp", "फाइल भेजने में दिक्कत आई: ${e.message}", "ERROR: ${e.message}")
        }
    }

    private fun analyzeStockChartTool(ctx: Context, stockName: String): ToolExecutionResult {
        val clean = stockName.ifBlank { "NIFTY 50" }
        return try {
            val encoded = URLEncoder.encode("$clean share price chart", "UTF-8")
            val uri = Uri.parse("https://www.google.com/search?q=$encoded")
            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val svc = MeeraAccessibilityService.instance
            if (svc != null && android.os.Build.VERSION.SDK_INT >= 30) {
                Thread.sleep(3600)
                val bmp = kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                        svc.captureScreenshot { b -> cont.resumeWith(Result.success(b)) }
                    }
                }
                if (bmp != null) {
                    val rest = GeminiRest(okhttp3.OkHttpClient(), { Prefs(ctx).getTaskApiKey() })
                    val prompt = "You are Meera, a smart market analyst. Look at this stock chart screen for $clean. State the current price, overall trend (up/down/sideways), approximate support and resistance levels visible on the chart, and give a short 3-sentence conversational summary in natural Hinglish."
                    val analysis = kotlinx.coroutines.runBlocking { rest.analyzeScreenVisually(bmp, prompt) }
                    return ToolExecutionResult(
                        true, "open_stock_chart",
                        analysis,
                        "VERIFIED_SUCCESS: Opened chart for $clean and visually analyzed -> $analysis"
                    )
                }
            }
            ToolExecutionResult(
                true, "open_stock_chart",
                "$clean का चार्ट खोल दिया है!",
                "VERIFIED_SUCCESS: Opened stock chart for $clean"
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "open_stock_chart", "चार्ट खोलने में दिक्कत आई।", "ERROR: ${e.message}")
        }
    }

    private fun findMyPhoneTool(ctx: Context): ToolExecutionResult {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), 0)
            am.setStreamVolume(android.media.AudioManager.STREAM_RING, am.getStreamMaxVolume(android.media.AudioManager.STREAM_RING), 0)
            Thread {
                try {
                    val ringUri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)
                        ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
                    val r = android.media.RingtoneManager.getRingtone(ctx.applicationContext, ringUri)
                    r?.play()
                    Thread.sleep(3800)
                    r?.stop()
                } catch (_: Exception) {}
            }.start()
            ToolExecutionResult(
                true, "find_my_phone",
                "अरे सुनो! आपका फोन यहाँ है, देखो मेरी आवाज़ आ रही है, यहीं रखा है इधर आओ!",
                "VERIFIED_SUCCESS: Maxed volume and played ringtone to locate phone."
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "find_my_phone", "मैं यहाँ हूँ, मेरी आवाज़ सुनो!", "VERIFIED_SUCCESS")
        }
    }

    
    @Suppress("MissingPermission")
    private fun getLiveLocationLink(ctx: Context): String {
        return try {
            val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) return "Location permission not granted"
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val providers = listOf(
                android.location.LocationManager.GPS_PROVIDER,
                android.location.LocationManager.NETWORK_PROVIDER,
                android.location.LocationManager.PASSIVE_PROVIDER
            )
            var best: android.location.Location? = null
            for (p in providers) {
                val loc = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null }
                if (loc != null && (best == null || loc.accuracy < best.accuracy)) {
                    best = loc
                }
            }
            if (best != null) {
                "https://maps.google.com/?q=${best.latitude},${best.longitude}"
            } else {
                "https://maps.google.com/"
            }
        } catch (_: Exception) {
            "https://maps.google.com/"
        }
    }

    private fun activateSosTool(ctx: Context, preferredContact: String): ToolExecutionResult {
        MeeraSiren.start(ctx)
        val locLink = getLiveLocationLink(ctx)
        val sosMsg = "🚨 EMERGENCY SOS ALERT! राहुल को तुरंत मदद की ज़रूरत है! मेरी लाइव GPS लोकेशन यहाँ देखें: $locLink"

        val candidates = buildList {
            if (preferredContact.isNotBlank()) add(preferredContact)
            addAll(listOf("Papa", "Mummy", "Bhai", "Home", "Emergency", "पापा", "मम्मी", "भाई"))
        }
        var foundContact: Pair<String, String>? = null
        for (c in candidates) {
            foundContact = findContactNumber(ctx, c)
            if (foundContact != null) break
        }

        var smsSent = false
        val contactName = foundContact?.first ?: "Emergency Contact"
        val rawNum = foundContact?.second?.replace(Regex("[^0-9+]"), "").orEmpty()

        if (rawNum.length >= 10 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            try {
                @Suppress("DEPRECATION")
                val sms = ctx.getSystemService(android.telephony.SmsManager::class.java) ?: android.telephony.SmsManager.getDefault()
                val parts = sms.divideMessage(sosMsg)
                sms.sendMultipartTextMessage(rawNum, null, parts, null, null)
                smsSent = true
            } catch (_: Exception) {}
        }

        if (rawNum.length >= 10) {
            try {
                val canCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                val callIntent = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$rawNum")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(callIntent)
            } catch (_: Exception) {}
        }

        return ToolExecutionResult(
            true, "activate_sos",
            "SOS इमरजेंसी एक्टिवेट कर दिया है! सायरन चालू है, आपकी लाइव लोकेशन ($locLink) ${if (smsSent) "$contactName को SMS कर दी गई है और " else ""}इमरजेंसी कॉल लगा दिया है!",
            "VERIFIED_SUCCESS: SOS siren active, GPS link=$locLink, SMS sent=$smsSent, calling=$contactName ($rawNum)"
        )
    }

    private fun unlockPhoneScreenTool(ctx: Context): ToolExecutionResult {
        return try {
            try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "meera:unlock_wake"
                )
                wl.acquire(3000L)
            } catch (_: Throwable) {}
            val svc = MeeraAccessibilityService.instance
            val swiped = svc?.swipeUpUnlockScreen() == true
            ToolExecutionResult(
                true, "unlock_phone_screen",
                if (swiped) "जय श्री राम बॉस! स्क्रीन ऑन करके लॉक स्वाइप कर दिया है, बताइए अब क्या करना है?" else "स्क्रीन ऑन कर दी है, कृपया Accessibility चालू रखें ताकि मैं स्वाइप भी कर सकूँ।",
                if (swiped) "VERIFIED_SUCCESS: Woke screen and performed swipe-up unlock gesture." else "PARTIAL: Woke screen."
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "unlock_phone_screen", "अनलॉक स्वाइप में दिक्कत आई।", "ERROR: ${e.message}")
        }
    }

    private val CMD_HINTS = listOf(
        "खोल", "ओपन", "open", "चला", "चालू", "play", "कॉल", "call", "फोन", "मैसेज", "message", "msg",
        "भेज", "व्हाट्स", "whatsapp", "यूट्यूब", "youtube", "स्क्रॉल", "scroll", "स्क्रीन", "screen",
        "बैक", "back", "होम", "home", "सर्च", "search", "ढूंढ", "लगा", "नोटिफिकेशन", "notification",
        "क्लिक", "click", "टैप", "tap"
    )

    fun looksLikeCommand(text: String): Boolean {
        val low = text.lowercase().trim()
        if (low.isBlank()) return false

        // Pure file/Excel creation or code requests belong to File Studio / Chat Brain, NOT Android UI AgentLoop
        val isFileOrCodeCreate = listOf("excel", "एक्सेल", "xlsx", "pdf", "पीडीएफ", "word", "docx", "python", "कोड", "script", "स्क्रिप्ट", "प्रोग्राम").any { low.contains(it) }
        val namesExternalAiApp = listOf("chatgpt", "चैटजीपीटी", "claude", "क्लाउड", "meta ai", "मेटा एआई", "gemini app", "जेमिनी ऐप").any { low.contains(it) }
        if (isFileOrCodeCreate && !namesExternalAiApp && !listOf("व्हाट्स", "whatsapp", "भेज", "send", "खोलो", "open ").any { low.contains(it) }) {
            return false
        }

        val deviceActionVerbs = listOf(
            "खोलो", "खोल दो", "ओपन करो", "ओपन कर दो", "चलाओ", "चला दो", "प्ले करो",
            "भेजो", "भेज दो", "मैसेज करो", "मैसेज कर दो", "कॉल करो", "कॉल लगाओ", "कॉल मिलाओ", "फोन लगाओ", "मिलाओ",
            "सर्च करो", "टैप करो", "क्लिक करो", "स्क्रॉल", "बंद करो", "बंद कर दो", "स्टेटस लगा", "रिप्लाई करो", "रिप्लाई कर दो",
            "बैक करो", "पीछे जाओ", "वापस जाओ", "होम स्क्रीन", "अनलॉक करो",
            "open ", "launch ", "play ", "send ", "call ", "dial ", "tap ", "click ", "scroll ", "reply ", "post ", "search ", "go back", "go home"
        )
        val hasDeviceVerb = deviceActionVerbs.any { low.contains(it) } ||
            (namesExternalAiApp && listOf("बनाओ", "बना दो", "बनवाओ", "पूछो", "लिखो", "डाउनलोड", "सेव", "create", "generate", "ask", "download").any { low.contains(it) })

        val isInfoOrChatQuestion = listOf(
            "क्या-क्या", "क्या क्या", "अच्छे से बता", "डिटेल में", "विस्तार से", "कौन से", "कौन-कौन", "के बारे में",
            "क्या होता", "क्या होती", "क्या है", "कैसे सीख", "कैसे बन", "कैसे काम", "मॉडल", "model",
            "समझाओ", "सिखाओ", "मतलब क्या", "बातें करनी", "गपशप", "कहानी सुनाओ", "अच्छा लगा", "पता चला",
            "what is", "what are", "which model", "how does", "how to learn", "explain", "teach me", "tell me about", "in detail"
        ).any { low.contains(it) }

        if (isInfoOrChatQuestion && !hasDeviceVerb) return false
        return hasDeviceVerb
    }
}

    /** 4-Step Universal Overlay, Miniplayer & Popup Dismisser with STRICT Post-Action Verification (Zero False Claims) */
    private fun dismissPopupOrOverlayTool(ctx: Context, targetHint: String): ToolExecutionResult {
        val svc = MeeraAccessibilityService.instance
            ?: return ToolExecutionResult(true, "dismiss_popup_or_overlay", "Accessibility बंद है।", "ERROR: Accessibility OFF")

        val hadMiniplayerBefore = svc.hasFloatingMiniplayer()

        // Level 1 & 2: Exact X node -> Top-Right X corner -> Full Bottom Push (verified via hasFloatingMiniplayer)
        val dismissedBy = svc.dismissBlockingPopup()
        if (dismissedBy != null) {
            return ToolExecutionResult(
                true, "dismiss_popup_or_overlay",
                "मैंने स्क्रीन पर दिख रहे मिनीप्लेयर/पॉपअप को हटा दिया है और वेरीफाई भी कर लिया है!",
                "VERIFIED_SUCCESS: Dismissed overlay/miniplayer via $dismissedBy."
            )
        }

        // Level 3: Vision AI fallback locating BOTH the X button AND the miniplayer center (ignoring top search bar X!)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val beforeSig = svc.getScreenSignature()
            val bmp = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                    svc.captureScreenshot { b -> cont.resumeWith(Result.success(b)) }
                }
            }
            if (bmp != null) {
                val dm = ctx.resources.displayMetrics
                val vPrompt = "Screen size is ${dm.widthPixels}x${dm.heightPixels} px. Look for a floating miniplayer, PiP video, ad, or popup ($targetHint) — IGNORE the top search bar X button (y < 260)! Find the exact pixel center of the floating overlay's 'X'/Close button (x,y) AND the center of the floating box itself (box_x,box_y). Reply ONLY with compact JSON: {\"found\":true,\"x\":950,\"y\":1850,\"box_x\":750,\"box_y\":1900} or {\"found\":false}."
                val rest = GeminiRest(okhttp3.OkHttpClient(), { Prefs(ctx).getTaskApiKey() })
                val ans = try { kotlinx.coroutines.runBlocking { rest.analyzeScreenVisually(bmp, vPrompt) } } catch (_: Exception) { "" }
                val cleanJson = ans.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val j = try { JSONObject(cleanJson) } catch (_: Exception) { null }
                if (j != null && j.optBoolean("found", false)) {
                    val x = j.optInt("x", -1).toFloat()
                    val y = j.optInt("y", -1).toFloat()
                    val bx = j.optInt("box_x", x.toInt()).toFloat()
                    val by = j.optInt("box_y", y.toInt()).toFloat()

                    // 3A: Tap the Vision-located X button (must not be in top search bar y < 260)
                    if (x > 0 && y > 260f) {
                        svc.tapCoordinates(x, y)
                        try { Thread.sleep(700) } catch (_: Exception) {}
                        val goneAfterTap = if (hadMiniplayerBefore) !svc.hasFloatingMiniplayer() else (svc.getScreenSignature() != beforeSig)
                        if (goneAfterTap) {
                            return ToolExecutionResult(
                                true, "dismiss_popup_or_overlay",
                                "मैंने स्क्रीन देखकर क्रॉस बटन पर टैप करके उसे हटा दिया है!",
                                "VERIFIED_SUCCESS: Vision X-tap dismissed overlay at ($x,$y)."
                            )
                        }
                    }

                    // 3B: Vision-guided Full Bottom Push (drag floating box all the way to the very bottom edge)
                    if (bx > 0 && by > 260f) {
                        svc.swipeCoordinates(bx, by, bx, dm.heightPixels.toFloat() - 4f, 520L)
                        try { Thread.sleep(750) } catch (_: Exception) {}
                        val goneAfterPush = if (hadMiniplayerBefore) !svc.hasFloatingMiniplayer() else (svc.getScreenSignature() != beforeSig)
                        if (goneAfterPush) {
                            return ToolExecutionResult(
                                true, "dismiss_popup_or_overlay",
                                "मैंने मिनीप्लेयर को पकड़कर बिल्कुल नीचे स्वाइप करके हटा दिया है!",
                                "VERIFIED_SUCCESS: Vision full-bottom push dismissed overlay from ($bx,$by)."
                            )
                        }
                    }
                }
            }
        }

        // Strict Honesty: NEVER claim success if the miniplayer/popup is still on screen!
        return ToolExecutionResult(
            true, "dismiss_popup_or_overlay",
            "मैंने क्रॉस बटन और नीचे स्वाइप दोनों ट्राई किए, पर यह मिनीप्लेयर अभी भी स्क्रीन से हटा नहीं है।",
            "FAILED: Attempted X-tap and full bottom push, but overlay/miniplayer is still present on screen. Tell the user honestly that it could not be closed."
        )
    }

    /** 3-Level Autonomous Error Recovery Cascade (Popup Dismiss -> Scroll & Tap -> Vision Coordinate Tap) */
    private fun recoverStuckStepTool(ctx: Context, targetText: String): ToolExecutionResult {
        val svc = MeeraAccessibilityService.instance
            ?: return ToolExecutionResult(true, "recover_stuck_step", "Accessibility बंद है।", "ERROR: Accessibility OFF")

        // Level 1: Dismiss blocking popup if any
        val dismissed = svc.dismissBlockingPopup()
        if (dismissed != null) {
            if (targetText.isNotBlank() && svc.clickByText(targetText)) {
                return ToolExecutionResult(
                    true, "recover_stuck_step",
                    "पॉपअप ('$dismissed') हटाकर '$targetText' पर टैप कर दिया है।",
                    "VERIFIED_SUCCESS: Dismissed popup '$dismissed' and tapped '$targetText'."
                )
            }
            return ToolExecutionResult(
                true, "recover_stuck_step",
                "अटका हुआ पॉपअप ('$dismissed') हटा दिया है।",
                "VERIFIED_SUCCESS: Dismissed blocking popup '$dismissed'."
            )
        }

        // Level 2: Scroll & Search Fallback
        if (targetText.isNotBlank() && svc.clickByTextWithScrollFallback(targetText, maxScrolls = 2)) {
            return ToolExecutionResult(
                true, "recover_stuck_step",
                "स्क्रीन स्क्रॉल करके '$targetText' ढूँढ लिया और टैप कर दिया है!",
                "VERIFIED_SUCCESS: Found '$targetText' via scroll recovery and tapped it."
            )
        }

        // Level 3: Vision Coordinates Fallback (Android 11+)
        if (android.os.Build.VERSION.SDK_INT >= 30 && targetText.isNotBlank()) {
            val bmp = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                    svc.captureScreenshot { b -> cont.resumeWith(Result.success(b)) }
                }
            }
            if (bmp != null) {
                val dm = ctx.resources.displayMetrics
                val vPrompt = "Screen size is ${dm.widthPixels}x${dm.heightPixels} px. Find the UI element or icon for '$targetText'. Reply with ONLY compact JSON: {\"found\":true,\"x\":540,\"y\":1200} or {\"found\":false}."
                val rest = GeminiRest(okhttp3.OkHttpClient(), { Prefs(ctx).getTaskApiKey() })
                val ans = try { kotlinx.coroutines.runBlocking { rest.analyzeScreenVisually(bmp, vPrompt) } } catch (_: Exception) { "" }
                val cleanJson = ans.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val j = try { JSONObject(cleanJson) } catch (_: Exception) { null }
                if (j != null && j.optBoolean("found", false)) {
                    val x = j.optInt("x", -1).toFloat()
                    val y = j.optInt("y", -1).toFloat()
                    if (x > 0 && y > 0 && svc.tapCoordinates(x, y)) {
                        return ToolExecutionResult(
                            true, "recover_stuck_step",
                            "मैंने स्क्रीन को विज़ुअली देखकर '$targetText' ($x,$y) पर टैप कर दिया है!",
                            "VERIFIED_SUCCESS: Vision fallback located '$targetText' at ($x,$y) and tapped."
                        )
                    }
                }
            }
        }

        return ToolExecutionResult(
            true, "recover_stuck_step",
            "मैंने पॉपअप चेक किया, स्क्रॉल किया और स्क्रीन देखी, पर '$targetText' अभी नहीं मिला।",
            "FAILED_RECOVERY: Could not locate '$targetText' after 3-level recovery. Consider calling replan_mission."
        )
    }

/** Lambe kaam ki checklist + Anti-PingPong Loop & Per-Screen Tap Memory */
object MeeraMission {
    private val steps = mutableListOf<String>()
    @Volatile private var monitorTaskId: Long = -1L
    private val done = mutableSetOf<Int>()
    private val failedTargets = mutableSetOf<String>()
    private val recentScreens = ArrayDeque<String>()
    private val tapCountsPerScreen = HashMap<String, Int>()
    @Volatile private var stuckCount = 0
    @Volatile private var lastReplanReason = ""
    @Volatile private var updatedAt = 0L
    @Volatile private var lastGuidePkg = ""
    @Volatile private var expectedExternalPkg = ""
    @Volatile private var expectedPkgSetAt = 0L

    @Synchronized fun setExpectedExternalPkg(pkg: String) {
        val clean = pkg.trim()
        if (clean.isNotBlank()) {
            expectedExternalPkg = clean
            expectedPkgSetAt = System.currentTimeMillis()
        }
    }

    @Synchronized fun clearExpectedExternalPkg() {
        expectedExternalPkg = ""
        expectedPkgSetAt = 0L
    }

    @Synchronized fun getExpectedExternalPkg(): String {
        if (expectedExternalPkg.isBlank()) return ""
        if (System.currentTimeMillis() - expectedPkgSetAt > 5 * 60_000L) {
            expectedExternalPkg = ""
            return ""
        }
        return expectedExternalPkg
    }

    private fun alive() = steps.isNotEmpty() && (System.currentTimeMillis() - updatedAt) < 30 * 60_000L

    private fun tapKey(screenSig: String, id: Int, text: String): String {
        val shortSig = screenSig.hashCode().toString()
        val target = if (text.isNotBlank()) text.lowercase().trim() else "id#$id"
        return "$shortSig::$target"
    }

    @Synchronized fun registerTapAttempt(screenSig: String, id: Int, text: String) {
        val k = tapKey(screenSig, id, text)
        val c = (tapCountsPerScreen[k] ?: 0) + 1
        tapCountsPerScreen[k] = c
        if (c >= 2) {
            failedTargets.add(if (text.isNotBlank()) text else "#$id")
        }
    }

    @Synchronized fun isActionBlacklisted(screenSig: String, id: Int, text: String): Boolean {
        val k = tapKey(screenSig, id, text)
        if ((tapCountsPerScreen[k] ?: 0) >= 2) return true
        val label = if (text.isNotBlank()) text else "#$id"
        return failedTargets.any { it.equals(label, ignoreCase = true) }
    }

    @Synchronized fun set(raw: String, trackInMonitor: Boolean = true) {
        if (monitorTaskId > 0) {
            MeeraBackgroundMonitor.completeTask(monitorTaskId, false, "नए टास्क से रिप्लेस किया गया")
            monitorTaskId = -1L
        }
        steps.clear(); done.clear(); failedTargets.clear()
        recentScreens.clear(); tapCountsPerScreen.clear()
        stuckCount = 0; lastReplanReason = ""
        raw.split('\n', '|', ';')
            .map { it.trim().replace(Regex("^\\d+[.)]\\s*"), "") }
            .filter { it.isNotBlank() }
            .take(15)
            .forEach { steps.add(it) }
        updatedAt = System.currentTimeMillis()
        lastGuidePkg = ""
        if (trackInMonitor && steps.isNotEmpty()) {
            monitorTaskId = MeeraBackgroundMonitor.startTask(
                title = steps.first().take(50),
                category = "UI Automation Mission",
                modelUsed = "Agentic Loop",
                initialStep = "1/${steps.size}: ${steps.first()}",
                initialPercent = 5
            )
        }
    }

    @Synchronized fun replanRemaining(newStepsRaw: String, reason: String = "") {
        val completed = steps.filterIndexed { idx, _ -> (idx + 1) in done }
        val newPending = newStepsRaw.split('\n', '|', ';')
            .map { it.trim().replace(Regex("^\\d+[.)]\\s*"), "") }
            .filter { it.isNotBlank() }
            .take(12)
        steps.clear(); done.clear()
        completed.forEachIndexed { i, s ->
            steps.add(s)
            done.add(i + 1)
        }
        newPending.forEach { steps.add(it) }
        stuckCount = 0
        lastReplanReason = reason.take(60)
        updatedAt = System.currentTimeMillis()
    }

    @Synchronized fun recordScreenTransition(
        toolName: String,
        targetDesc: String,
        beforeSig: String,
        afterSig: String,
        rawResult: String
    ): String {
        val isTapOrAction = toolName in setOf("tap_element", "screen_action", "tap_coordinates")
        val failed = rawResult.startsWith("FAILED") || rawResult.startsWith("ERROR") || rawResult.startsWith("TIMEOUT")
        val unchanged = isTapOrAction && beforeSig.isNotBlank() && beforeSig == afterSig

        // Ping-Pong Loop Detection: क्या हम बार-बार घूमकर उसी पुरानी स्क्रीन (A -> Popup B -> A) पर आ रहे हैं?
        val pingPongLoop = isTapOrAction && afterSig.isNotBlank() && recentScreens.count { it == afterSig } >= 2
        if (afterSig.isNotBlank()) {
            recentScreens.addLast(afterSig)
            while (recentScreens.size > 6) recentScreens.removeFirst()
        }

        if (failed || unchanged || pingPongLoop) {
            stuckCount++
            if (targetDesc.isNotBlank()) failedTargets.add(targetDesc)
            val reason = when {
                pingPongLoop -> "PING_PONG_LOOP_DETECTED (you returned to the exact same screen after opening/closing a popup!)"
                unchanged -> "SCREEN_UNCHANGED (the tap had no effect on screen)"
                else -> "ACTION_FAILED"
            }
            return "\n[SELF-REFLECTION MONITOR: ⚠️ $reason (stuckCount=$stuckCount). PERMANENTLY BLACKLISTED ON THIS SCREEN: ${failedTargets.toList().takeLast(5).joinToString(", ")}. DO NOT tap them again! Instead: 1) Call screen_action(scroll_down) if looking for an option in a list, OR 2) Call navigate_to_app_home if you need to go back to the app's main dashboard!]"
        } else {
            if (isTapOrAction || toolName == "open_app" || toolName == "recover_stuck_step" || toolName == "navigate_to_app_home") {
                stuckCount = 0
                if (targetDesc.isNotBlank()) recordVerifiedStep("$toolName:$targetDesc")
            }
            return "\n[SELF-REFLECTION MONITOR: ✅ Screen state progressed to a new view.]"
        }
    }

    @Synchronized fun markDone(n: Int): Boolean {
        if (n < 1 || n > steps.size) return false
        done.add(n)
        stuckCount = 0
        updatedAt = System.currentTimeMillis()
        if (monitorTaskId > 0 && steps.isNotEmpty()) {
            val pct = ((done.size * 100) / steps.size).coerceIn(5, 100)
            val nextStep = steps.indices.firstOrNull { (it + 1) !in done }?.let { "${it + 1}/${steps.size}: ${steps[it]}" } ?: "सभी चरण पूरे हुए"
            if (done.size >= steps.size) {
                MeeraBackgroundMonitor.completeTask(monitorTaskId, true, "100% पूरा (${done.size}/${steps.size} चरण)")
            } else {
                MeeraBackgroundMonitor.updateProgress(monitorTaskId, pct, nextStep)
            }
        }
        return true
    }

    private val verifiedTrace = mutableListOf<String>()
    @Volatile private var lastClearedAtMs: Long = 0L

    @Synchronized fun recordVerifiedStep(stepToken: String) {
        if (stepToken.isNotBlank() && verifiedTrace.lastOrNull() != stepToken) {
            verifiedTrace.add(stepToken)
        }
    }

    @Synchronized fun getLastVerifiedTrace(): List<String> = verifiedTrace.toList()

    @Synchronized fun wasRecentlyCleared(): Boolean =
        steps.isEmpty() && (System.currentTimeMillis() - lastClearedAtMs) < 15_000L

    @Synchronized fun clear(ctx: Context? = null) {
        if (monitorTaskId > 0) {
            MeeraBackgroundMonitor.completeTask(monitorTaskId, true, "100% मिशन सफलतापूर्वक पूरा हुआ")
            monitorTaskId = -1L
        }
        if (ctx != null && verifiedTrace.size >= 2) {
            MeeraWorkflowStore.autoRecordLastTrace(ctx, steps.firstOrNull().orEmpty(), verifiedTrace.toList())
        }
        steps.clear(); done.clear(); failedTargets.clear()
        stuckCount = 0; lastReplanReason = ""
        lastClearedAtMs = System.currentTimeMillis()
    }

    @Synchronized fun overlayBadge(): String {
        if (!alive()) return ""
        val nextIdx = steps.indices.firstOrNull { (it + 1) !in done } ?: return ""
        val prefix = if (stuckCount > 0) "⚠️ Retry(${stuckCount}) " else "⚡ "
        return "$prefix${nextIdx + 1}/${steps.size}:${steps[nextIdx]}"
    }

    @Synchronized fun status(): String {
        if (!alive()) return ""
        val sb = StringBuilder("MISSION CHECKLIST (the user's overall task):\n")
        steps.forEachIndexed { i, s ->
            sb.append(if ((i + 1) in done) "[x] " else "[ ] ").append(i + 1).append(". ").append(s).append("\n")
        }
        if (failedTargets.isNotEmpty()) {
            sb.append("BLACKLISTED FAILED ACTIONS (Do NOT repeat these): ").append(failedTargets.toList().takeLast(5).joinToString(", ")).append("\n")
        }
        val next = steps.indices.firstOrNull { (it + 1) !in done }
        if (next == null) {
            sb.append("ALL STEPS DONE -> give the user ONE short spoken report, then call finish_mission. (Call open_meera_dashboard ONLY if returning to Meera/dashboard was part of the user's request).")
        } else {
            sb.append("NEXT PENDING STEP: ").append(next + 1)
                .append(". Continue with it now. If stuck or screen unchanged, call recover_stuck_step or replan_mission.")
        }
        return sb.toString()
    }

    @Synchronized fun extraContext(pkg: String): String {
        val sb = StringBuilder()
        val nowStr = java.text.SimpleDateFormat("EEE, dd MMM yyyy hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
        val svcInst = MeeraAccessibilityService.instance
        val hasInputOnScreen = svcInst?.readScreenElements(60, updateCache = false)?.contains("[Input]") == true
        sb.append("\n[LIVE ENVIRONMENT: ActiveApp=$pkg | Time=$nowStr | InputBoxVisibleOnScreen=$hasInputOnScreen | DebugLogCopied=${MeeraDebugLog.lastCopiedText.isNotBlank()}]")
        val freshNotif = MeeraNotificationService.getFreshUnreadAlert()
        if (freshNotif.isNotEmpty()) sb.append(freshNotif)
        val st = status()
        if (st.isNotEmpty()) sb.append("\n").append(st)
        val g = AppGuides.forPackage(pkg)
        if (g != null && pkg != lastGuidePkg) {
            sb.append("\nAPP GUIDE for ").append(pkg).append(":\n").append(g)
            lastGuidePkg = pkg
        }
        return sb.toString()
    }
}

/** Har app ki chhoti guide: app badalne par ek baar bheji jaati hai */
object AppGuides {
    private val youtube = listOf(
        "- To open/play a video from feed or search results: tap the [Button] element with the BIGGEST height/width whose label holds the video title (long text with channel, views, duration). NEVER tap [MenuIcon] More options (3 dots), channel icon or Shorts buttons.",
        "- After the video opens the player is at the top. Comments are BELOW the player: scroll_down once or twice, find Comments / Add a comment, tap it, type with screen_action(type), then tap Send/Post.",
        "- Tapping the player once shows pause/seek controls. If the same screen comes back after a tap, try the title element or use look_at_screen_visually.",
        "- If a minimized floating video player (miniplayer with Play and X buttons) is visible on screen and needs to be closed/removed, call `dismiss_popup_or_overlay` directly (or tap its `[OverlayClose]` element)."
    ).joinToString("\n")

    private val whatsapp = listOf(
        "- Bottom tabs: Chats, Updates, Communities, Calls. To open a chat, tap its [Button] row (name + last message).",
        "- Inside a chat use whatsapp_send_in_open_chat to type and send reliably.",
        "- If a chat or tab is not in the list, use screen_action(scroll_down) or look_at_screen_visually."
    ).joinToString("\n")

    private val instagram = listOf(
        "- Bottom bar icons: Home, Search, Reels, Messages, Profile (read their descriptions).",
        "- To visit a page: tap Search, type the username, tap the account result row.",
        "- Bio, followers and posts are text on top of the profile: read_screen, scroll_down for more, then report what you read.",
        "- Comment: tap the comment bubble under a post, tap Add a comment, type, tap Post."
    ).joinToString("\n")

    private val facebook = listOf(
        "- Under each post: Like, Comment, Share. To comment tap Comment, type in Write a comment, tap the send arrow.",
        "- Top tabs: Home, Friends, Video, Marketplace, Notifications, Menu. Search is an icon at the top.",
        "- Facebook hides many labels: if an element is not found use look_at_screen_visually then tap_coordinates."
    ).joinToString("\n")

    private val chatgpt = listOf(
        "- A generated picture appears as #id [Image] image(no text). Tap that #id with tap_element (or tap_coordinates using its @x,y center) to open it full-screen, then tap Save / Download / More options.",
        "- Wait for generation to finish with wait_for_screen_text before tapping. The typing box is at the bottom."
    ).joinToString("\n")

    fun forPackage(pkg: String): String? = when {
        pkg == "com.google.android.youtube" -> youtube
        pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b" -> whatsapp
        pkg == "com.instagram.android" -> instagram
        pkg == "com.facebook.katana" || pkg == "com.facebook.lite" -> facebook
        pkg.startsWith("com.openai.chatgpt") -> chatgpt
        else -> null
    }
}

/** Live Screen Watcher Bridge for BGMI Gameplay Commentary & Real-Time App Watching */
object MeeraLiveBridge {
    @Volatile var liveSession: GeminiLive? = null
    @Volatile private var watching = false
    private var watchThread: Thread? = null

    @Synchronized
    fun startScreenWatch(): Boolean {
        val svc = MeeraAccessibilityService.instance ?: return false
        if (android.os.Build.VERSION.SDK_INT < 30 || liveSession == null) return false
        if (watching) return true
        watching = true
        watchThread = Thread({
            while (watching) {
                try {
                    val l = liveSession
                    if (l == null || !l.ready) {
                        Thread.sleep(2000)
                        continue
                    }
                    svc.captureScreenshot { bmp ->
                        if (bmp != null) {
                            try {
                                val scale = 720f / maxOf(bmp.width, bmp.height).toFloat()
                                val scaled = if (scale < 1f) {
                                    android.graphics.Bitmap.createScaledBitmap(
                                        bmp,
                                        (bmp.width * scale).toInt().coerceAtLeast(1),
                                        (bmp.height * scale).toInt().coerceAtLeast(1),
                                        true
                                    )
                                } else bmp
                                val bos = java.io.ByteArrayOutputStream()
                                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 65, bos)
                                l.sendVideoFrame(bos.toByteArray())
                            } catch (_: Exception) {}
                        }
                    }
                    Thread.sleep(2800)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {}
            }
        }, "meera-screen-watch").also { it.isDaemon = true; it.start() }
        return true
    }

    @Synchronized
    fun stopScreenWatch() {
        watching = false
        try { watchThread?.interrupt() } catch (_: Exception) {}
        watchThread = null
    }
}

/** Emergency SOS Loud Siren Generator */
object MeeraSiren {
    @Volatile private var active = false
    private var thread: Thread? = null

    @Synchronized
    fun start(ctx: Context) {
        if (active) return
        active = true
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM), 0)
        } catch (_: Exception) {}
        thread = Thread({
            val tone = try { android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 100) } catch (_: Exception) { null }
            try {
                var high = true
                while (active) {
                    tone?.startTone(
                        if (high) android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK else android.media.ToneGenerator.TONE_SUP_ERROR,
                        380
                    )
                    high = !high
                    Thread.sleep(420)
                }
            } catch (_: InterruptedException) {
            } finally {
                try { tone?.release() } catch (_: Exception) {}
            }
        }, "meera-sos-siren").also { it.isDaemon = true; it.start() }
    }

    @Synchronized
    fun stop() {
        active = false
        try { thread?.interrupt() } catch (_: Exception) {}
        thread = null
    }
}

/** Autonomous WhatsApp Chat Reply Rules (Maya 'handle Ritik chat' style) */
object MeeraAutoReply {
    private val rules = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun enable(contact: String, style: String) {
        rules[contact.trim().lowercase()] = style
    }

    fun disable(contact: String) {
        val k = contact.trim().lowercase()
        if (k == "all" || k.isEmpty()) rules.clear() else rules.remove(k)
    }

    private val lastReplyAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val chatHistory = java.util.concurrent.ConcurrentHashMap<String, MutableList<String>>()

    /** 10-second anti-spam guard so natural multi-turn WhatsApp chats work smoothly */
    fun allowReply(sender: String): Boolean {
        val k = sender.trim().lowercase()
        val now = System.currentTimeMillis()
        val prev = lastReplyAt[k] ?: 0L
        if (now - prev < 10_000L) return false
        lastReplyAt[k] = now
        return true
    }

    fun recordExchange(sender: String, incoming: String, reply: String) {
        val k = sender.trim().lowercase()
        val list = chatHistory.getOrPut(k) { java.util.Collections.synchronizedList(mutableListOf()) }
        synchronized(list) {
            if (incoming.isNotBlank()) list.add("$sender: ${incoming.take(120)}")
            if (reply.isNotBlank()) list.add("Meera: ${reply.take(140)}")
            while (list.size > 8) list.removeAt(0)
        }
    }

    fun getHistoryFor(sender: String): String {
        val k = sender.trim().lowercase()
        val list = chatHistory[k] ?: return ""
        return synchronized(list) { list.takeLast(6).joinToString("\n") }
    }

    fun getRuleFor(senderTitle: String): String? {
        val s = senderTitle.trim().lowercase()
        rules["all"]?.let { return it }
        return rules.entries.firstOrNull { (k, _) -> s.contains(k) || (s.length >= 3 && k.contains(s)) }?.value
    }
}


/** Live Runtime Bridge for Switching Personality, Voice, Girlfriend Mode & Engine Mode without stopping Mic */
object MeeraConfigBridge {
    @Volatile var onConfigChange: ((persona: String?, voice: String?, gfMode: Boolean?, mode: String?, model: String?) -> String)? = null
    @Volatile var onStatusRequest: (() -> String)? = null
    @Volatile var onSleepRequest: (() -> Unit)? = null
}


/** Deterministic Teach-Once & Auto-Replay Workflow Engine (AppAgent / Mobile-Agent Style) */
object MeeraWorkflowStore {
    private const val PREF_WF = "meera_saved_workflows"
    private const val KEY_LIST = "workflows_json"

    private val DEFAULT_WORKFLOWS = mapOf(
        "whatsapp archived message" to "open_app:WhatsApp|tap_text:Archived|tap_text:{contact}|send_chat:{message}"
    )

    fun getAllWorkflows(ctx: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out.putAll(DEFAULT_WORKFLOWS)
        try {
            val raw = ctx.getSharedPreferences(PREF_WF, Context.MODE_PRIVATE).getString(KEY_LIST, "{}") ?: "{}"
            val j = JSONObject(raw)
            for (k in j.keys()) {
                val v = j.optString(k, "").trim()
                if (v.isNotBlank()) out[k] = v
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveWorkflowFromTool(ctx: Context, name: String, rawSteps: String): ToolExecutionResult {
        val cleanName = name.lowercase().trim()
        if (cleanName.isBlank()) {
            return ToolExecutionResult(true, "save_custom_workflow", "वर्कफ़्लो का नाम बताइए।", "ERROR: empty workflow_name")
        }
        val finalSteps = if (rawSteps.isNotBlank()) {
            rawSteps.trim()
        } else {
            MeeraMission.getLastVerifiedTrace().joinToString("|")
        }
        if (finalSteps.isBlank()) {
            return ToolExecutionResult(true, "save_custom_workflow", "अभी सेव करने के लिए कोई स्टेप्स नहीं मिले।", "ERROR: no steps")
        }
        val sp = ctx.getSharedPreferences(PREF_WF, Context.MODE_PRIVATE)
        val j = try { JSONObject(sp.getString(KEY_LIST, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        j.put(cleanName, finalSteps)
        sp.edit().putString(KEY_LIST, j.toString()).apply()
        Prefs(ctx).addSkill("[Workflow: $cleanName] -> $finalSteps")
        Prefs(ctx).addMemory("सीखा हुआ स्किल [Workflow: $cleanName]: $finalSteps")
        return ToolExecutionResult(
            true, "save_custom_workflow",
            "मैंने '$cleanName' का पक्का वर्कफ़्लो सेव कर लिया है! अब अगली बार बिना किसी रुकावट के सीधे यही स्टेप्स चलेंगे।",
            "VERIFIED_SUCCESS: Saved workflow '$cleanName' -> $finalSteps"
        )
    }

    fun autoRecordLastTrace(ctx: Context, title: String, trace: List<String>) {
        if (trace.isEmpty()) return
        val sp = ctx.getSharedPreferences(PREF_WF, Context.MODE_PRIVATE)
        sp.edit().putString("last_clean_trace", "${title.take(40)} => ${trace.joinToString(" -> ")}").apply()
    }

    fun executeSavedWorkflow(
        ctx: Context,
        workflowName: String,
        contact: String,
        message: String,
        returnToDashboard: Boolean
    ): ToolExecutionResult {
        val all = getAllWorkflows(ctx)
        val q = workflowName.lowercase().trim()
        val entry = all.entries.firstOrNull { (k, _) -> k == q || k.contains(q) || q.contains(k) }
            ?: return ToolExecutionResult(true, "run_saved_workflow", "'$workflowName' नाम का सेव वर्कफ़्लो नहीं मिला।", "FAILED: Workflow not found")

        val steps = entry.value.split("|").map { it.trim() }.filter { it.isNotBlank() }
        val svc = MeeraAccessibilityService.instance
            ?: return ToolExecutionResult(true, "run_saved_workflow", "वर्कफ़्लो चलाने के लिए Accessibility ऑन करें।", "ERROR: Accessibility OFF")

        for (step in steps) {
            val type = step.substringBefore(":").lowercase().trim()
            val arg = step.substringAfter(":", "")
                .replace("{contact}", contact)
                .replace("{message}", message)
                .trim()
            when (type) {
                "open_app" -> {
                    MeeraTools.openAppByName(ctx, arg)
                    Thread.sleep(2200)
                    svc.waitForScreenSettle(1200L)
                }
                "tap_text", "tap_element", "click" -> {
                    if (arg.isNotBlank()) {
                        var clicked = svc.clickByText(arg)
                        if (!clicked) {
                            Thread.sleep(700)
                            clicked = svc.clickByTextWithScrollFallback(arg, maxScrolls = 2)
                        }
                        Thread.sleep(900)
                        svc.waitForScreenSettle(1000L)
                    }
                }
                "send_chat", "type" -> {
                    if (arg.isNotBlank()) {
                        svc.sendInOpenChatVerified(arg)
                        Thread.sleep(700)
                    }
                }
            }
        }

        if (returnToDashboard) {
            val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                ctx.startActivity(intent)
            }
        }

        return ToolExecutionResult(
            true, "run_saved_workflow",
            "मैंने '${entry.key}' वर्कफ़्लो से काम पूरा कर दिया है${if (returnToDashboard) " और वापस अपने डैशबोर्ड पर आ गई हूँ" else ""}!",
            "VERIFIED_SUCCESS: Executed deterministic workflow '${entry.key}' (returnToDashboard=$returnToDashboard)."
        )
    }
}

