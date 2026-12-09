package app.lunatv.core

/** Fixed presentation for the LAN UI. No external fonts, scripts, images or dependencies. */
data class LanPanelChrome(
    val title: String = "Settings",
    val language: String = "en",
    val back: String = "Back",
    val refresh: String = "Refresh",
    val disconnect: String = "Disconnect",
    val connected: String = "Connected · local network",
    val warning: String = "Local HTTP is not encrypted. Use a trusted network.",
    val login: String = "Connect",
    val pin: String = "TV PIN",
    val session: String = "Session: 30 minutes",
    val changed: String = "Settings changed on TV. Refresh to see the latest values.",
    val expired: String = "Session expired. Reconnect.",
    val unavailable: String = "Status unavailable"
)

internal object LanPanelStyle {
    const val CSS = """
:root{color-scheme:dark;--bg:#151b23;--nav:#1d2631;--surface:#273442;--raised:#344353;--accent:#529bcb;--focus:#344d65;--text:#f1f4f8;--secondary:#aebcc9;--divider:#394c60}
*{box-sizing:border-box}
body{margin:0 auto;padding:18px 20px 36px;max-width:1120px;background:var(--bg);color:var(--text);font:15px/1.45 system-ui,sans-serif}
header.brand{display:flex;align-items:center;gap:14px;padding:4px 0 16px;border-bottom:1px solid var(--divider)}
header.brand h1{color:var(--accent);font-size:23px;letter-spacing:1.5px;margin:0}
header.brand span{color:var(--secondary);font-size:14px}
h2{font-size:20px;margin:16px 0 12px;line-height:1.25}h3{font-size:14px;color:var(--accent);margin:18px 0 6px}
p{margin:8px 0;overflow-wrap:anywhere}small,.hint{color:var(--secondary);font-size:12px}
.shell{display:grid;grid-template-columns:230px minmax(0,1fr);gap:20px;margin-top:16px;align-items:start}
.sidebar{background:var(--nav);padding:10px;border:1px solid var(--divider);border-radius:4px;position:sticky;top:10px}
.sidebar summary{cursor:pointer;color:var(--secondary);padding:6px 8px;font-weight:600}
nav{display:grid;gap:4px;margin:6px 0 12px}nav a,.link-row,.back-row{display:flex;align-items:center;gap:12px;background:var(--surface);color:var(--text);text-decoration:none;padding:11px 12px;min-height:44px;border:1px solid transparent;border-radius:4px}
nav a.active{background:var(--raised);border-color:var(--accent)}
nav a:hover,.link-row:hover,.back-row:hover,.toggle:hover,.setting:hover{background:var(--focus)}
nav a svg{width:19px;height:19px;flex:none;color:var(--secondary)}
main{min-width:0;max-width:760px}.back-row{background:transparent;color:var(--secondary);padding:5px 0;min-height:32px}
.link-row{margin:4px 0;justify-content:space-between}.link-row span:first-child{min-width:0;overflow-wrap:anywhere}.link-row .value{color:var(--secondary);text-align:right;font-size:13px;margin-left:auto}.chevron{color:var(--secondary);font-size:22px;line-height:1}
.setting{display:flex;align-items:center;gap:8px;background:var(--surface);border:1px solid transparent;border-radius:4px;margin:4px 0;padding:8px 12px;min-height:44px}
.setting label{display:flex;align-items:center;justify-content:space-between;gap:14px;flex:1;min-width:0;margin:0}
.setting label>span{min-width:0;overflow-wrap:anywhere}
.setting select,.setting input:not([type=hidden]){width:46%;min-width:0;max-width:310px;margin:0}
.setting button.apply{flex:none;padding:7px 10px}
.js .setting[data-auto] button.apply{display:none}
.toggle{display:flex;align-items:center;justify-content:space-between;text-align:left;width:100%;background:var(--surface);border:1px solid transparent;min-height:44px;padding:9px 12px;color:var(--text);font-weight:400;margin:4px 0}
.switch{width:38px;height:22px;background:var(--raised);border:1px solid var(--secondary);border-radius:12px;flex:none;position:relative}
.switch:after{content:'';position:absolute;top:3px;left:3px;width:14px;height:14px;background:var(--secondary);border-radius:50%}
.toggle[aria-pressed=true] .switch{background:var(--accent);border-color:var(--accent)}
.toggle[aria-pressed=true] .switch:after{left:19px;background:var(--text)}
form{margin:0}form.editor{padding:12px;background:var(--nav);border:1px solid var(--divider);border-radius:4px;margin:8px 0}
label{display:block;margin:10px 0}input,select,button{font:inherit;border-radius:4px}input,select{width:100%;padding:9px;background:var(--bg);color:var(--text);border:1px solid var(--divider);margin-top:5px}
input[type=checkbox]{width:auto;margin:0 6px 0 0;accent-color:var(--accent)}button{cursor:pointer;background:var(--focus);color:var(--text);padding:9px 14px;border:1px solid var(--divider);font-weight:600}
a{color:var(--accent)}a:focus-visible,button:focus-visible,input:focus-visible,select:focus-visible,summary:focus-visible{outline:2px solid var(--accent);outline-offset:1px}
p[role=status]{border-left:3px solid var(--accent);background:var(--surface);padding:9px 12px}
.confirm{background:var(--nav);border:1px solid var(--divider);margin:4px 0;padding:10px 12px;border-radius:4px}.confirm summary{cursor:pointer}.confirm form{padding:8px 0 0}.notice{padding:10px 12px;border:1px solid var(--accent);background:var(--surface);margin:8px 0}.notice[hidden]{display:none}.metric{display:flex;justify-content:space-between;gap:14px;background:var(--surface);border-radius:4px;padding:10px 12px;margin:4px 0}.metric span:last-child{color:var(--secondary);text-align:right}.editor details{margin:12px 0;padding:10px;border:1px solid var(--divider);border-radius:4px}.editor summary{cursor:pointer;color:var(--secondary)}.confirm button{margin-top:6px}
.footer{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-top:16px;padding-top:12px;border-top:1px solid var(--divider);flex-wrap:wrap}
.sidebar form button{width:100%;background:var(--nav);color:var(--secondary)}
.login{max-width:420px;margin:26px auto;background:var(--nav);padding:18px;border:1px solid var(--divider);border-radius:4px}
@media(max-width:680px){body{padding:12px 10px 24px}.shell{display:block;margin-top:8px}.sidebar{position:static;margin-bottom:12px;padding:6px}.sidebar nav{grid-template-columns:1fr 1fr}.sidebar nav a{font-size:13px;padding:8px;gap:6px}.sidebar nav a svg{width:16px;height:16px}main{max-width:none}.setting label{gap:8px}.setting select,.setting input:not([type=hidden]){width:49%}.setting{padding:8px}.link-row{padding:10px}.link-row .value{max-width:46%}header.brand h1{font-size:20px}}
@media(max-width:350px){.sidebar nav{grid-template-columns:1fr}.setting label{flex-wrap:wrap}.setting select,.setting input:not([type=hidden]){width:100%}}
"""
    fun icon(section: String): String {
        val path = when (section) {
            "playlists" -> "M4 5h16M4 10h16M4 15h10M4 20h10"
            "lan" -> "M3 9q9-8 18 0M6 13q6-5 12 0M9 17q3-3 6 0M12 21h.01"
            "playback" -> "M8 5l12 7-12 7z"
            "guide" -> "M4 5h16v16H4zM4 10h16M8 2v6M16 2v6"
            "appearance" -> "M3 4h18v16H3zM7 8h4v8H7zM14 8h3M14 12h3M14 16h3"
            "tmdb" -> "M3 5h18v14H3zM7 5v14M17 5v14M3 10h4M17 10h4M3 15h4M17 15h4"
            "remote" -> "M8 2h8q2 0 2 2v16q0 2-2 2H8q-2 0-2-2V4q0-2 2-2zM12 6v6M9 9h6M10 16h4M10 19h4"
            "diagnostics" -> "M2 12h4l3-7 5 14 3-7h5"
            else -> "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM12 11v6M12 7h.01"
        }
        return "<svg aria-hidden='true' viewBox='0 0 24 24' fill='none' stroke='currentColor' stroke-width='1.7' stroke-linecap='round' stroke-linejoin='round'><path d='$path'/></svg>"
    }
}
