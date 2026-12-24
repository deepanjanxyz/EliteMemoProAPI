package com.deepanjanxyz.notepad.core.webui

import kotlinx.html.ButtonType
import kotlinx.html.FormMethod
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.lang
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.stream.createHTML
import kotlinx.html.style
import kotlinx.html.title
import kotlinx.html.unsafe

/**
 * Server-rendered HTML pages built with kotlinx.html in a restrained VS Code-inspired palette.
 */
object WebUiHtml {
    fun loginPage(failed: Boolean = false): String = page("Sign in — Elite Memo Pro") {
        h1 { +"Elite Memo Pro" }
        p(classes = "sub") { +"Enter the session password configured on your phone." }
        if (failed) {
            p(classes = "error") { +"That password is not correct." }
        }
        form(action = "/login", method = FormMethod.post) {
            label {
                htmlFor = "password"
                +"Password"
            }
            input(type = InputType.password, name = "password") {
                id = "password"
                autoFocus = true
                required = true
                placeholder = "Session password"
                attributes["autocomplete"] = "current-password"
            }
            button(type = ButtonType.submit, classes = "primary") { +"Sign in" }
        }
        div(classes = "footer-links") {
            a(href = "/cert.html") { +"Certificate & HTTPS setup" }
            a(href = "/cert") { +"Download CA (.crt)" }
        }
    }

    fun certificateSetupPage(): String = page("Certificate setup — Elite Memo Pro") {
        h1 { +"Certificate & HTTPS setup" }
        p(classes = "sub") {
            +"Verify that the certificate fingerprint matches the one shown on your phone before trusting it."
        }
        p {
            +"Download the local CA, import it into your device or browser as a trusted root certificate, then reopen the browser workspace."
        }
        div(classes = "footer-links") {
            a(href = "/cert") { +"Download CA (.crt)" }
            a(href = "/cert.pem") { +"Download CA (.pem)" }
        }
        div(classes = "footer-links") {
            a(href = "/api/cert/status") { +"View fingerprint" }
            a(href = "/login") { +"Back to sign in" }
        }
    }

    private fun page(pageTitle: String, content: MAIN.() -> Unit): String = "<!DOCTYPE html>" + createHTML().html {
        lang = "en"
        head {
            meta(charset = "utf-8")
            meta(name = "viewport", content = "width=device-width, initial-scale=1, viewport-fit=cover")
            meta(name = "color-scheme", content = "light dark")
            title(pageTitle)
            style { unsafe { raw(LOGIN_CSS) } }
        }
        body {
            main(classes = "card", block = content)
        }
    }

    private const val LOGIN_CSS = """
:root{--bg:#f3f3f3;--surface:#ffffff;--border:#e5e5e5;--ink:#1f1f1f;--muted:#616161;--accent:#005fb8;--accent-hover:#004f99;--danger:#c42b1c}
@media (prefers-color-scheme:dark){:root{--bg:#1e1e1e;--surface:#252526;--border:#3c3c3c;--ink:#cccccc;--muted:#9d9d9d;--accent:#0078d4;--accent-hover:#1a86d9;--danger:#f48771}}
*{box-sizing:border-box}
body{margin:0;min-height:100vh;display:grid;place-items:center;padding:24px;background:var(--bg);color:var(--ink);font:14px/1.5 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif}
.card{width:100%;max-width:380px;background:var(--surface);border:1px solid var(--border);border-radius:6px;padding:28px 24px}
h1{margin:0 0 4px;font-size:18px;font-weight:600;letter-spacing:-0.01em}
.sub{margin:0 0 20px;color:var(--muted);font-size:13px}
.error{margin:0 0 14px;padding:8px 10px;border:1px solid var(--danger);border-radius:4px;color:var(--danger);font-size:13px;background:color-mix(in srgb,var(--danger) 8%,transparent)}
label{display:block;margin-bottom:6px;font-size:12px;font-weight:500;color:var(--muted)}
input{width:100%;padding:8px 10px;border:1px solid var(--border);border-radius:4px;background:var(--bg);color:var(--ink);font:inherit;outline:none}
input:focus{border-color:var(--accent)}
.primary{width:100%;margin-top:14px;padding:9px 14px;border:0;border-radius:4px;background:var(--accent);color:#fff;font:600 13px/1.2 inherit;cursor:pointer}
.primary:hover{background:var(--accent-hover)}
.footer-links{margin-top:18px;padding-top:14px;border-top:1px solid var(--border);display:flex;justify-content:space-between;gap:12px;font-size:12px}
.footer-links a{color:var(--accent);text-decoration:none}
.footer-links a:hover{text-decoration:underline}
"""
}
