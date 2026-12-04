package com.mycompany.routeph1;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Properties;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Sends email through Gmail SMTP (SSL, port 465) with no external library. */
public class Mailer {

    static String user, appPass, brevoKey = "", fromEmail = "", fromName = "RoutePH", scriptUrl = "", scriptSecret = "";

    public static void init(Properties cfg) {
        user = cfg.getProperty("mail.user", "").trim();
        appPass = cfg.getProperty("mail.appPassword", "").replace(" ", "").trim();
        brevoKey = cfg.getProperty("mail.brevoApiKey", "").trim();
        fromEmail = cfg.getProperty("mail.from", "").trim();
        fromName = cfg.getProperty("mail.fromName", "RoutePH").trim();
        scriptUrl = cfg.getProperty("mail.scriptUrl", "").trim();
        scriptSecret = cfg.getProperty("mail.scriptSecret", "").trim();
    }

    /** True when emails go out through the Brevo HTTP API (works on free Render, where SMTP is blocked). */
    /** True when emails go out through a Google Apps Script web app (sends from your own Gmail, free, no domain needed). */
    public static boolean usesScript() { return !scriptUrl.isEmpty(); }

    public static boolean usesBrevo() { return !brevoKey.isEmpty() && !fromEmail.isEmpty(); }

    public static String mode() { return usesScript() ? "Google Apps Script" : usesBrevo() ? "Brevo (" + fromEmail + ")" : "Gmail (" + user + ")"; }

    public static boolean isConfigured() {
        if (usesScript() || usesBrevo()) return true;
        return !user.isEmpty() && !user.startsWith("yourgmail") && !appPass.isEmpty() && !appPass.startsWith("xxxx");
    }

    private static String q(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': break;
                case '\t': b.append("\\t"); break;
                default: if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private static void sendBrevo(String to, String subject, String html) throws IOException {
        String body = "{\"sender\":{\"name\":" + q(fromName) + ",\"email\":" + q(fromEmail) + "},"
                + "\"to\":[{\"email\":" + q(to) + "}],"
                + "\"subject\":" + q(subject) + ",\"htmlContent\":" + q(html) + "}";
        try {
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("api-key", brevoKey).header("accept", "application/json").header("content-type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            java.net.http.HttpResponse<String> res = java.net.http.HttpClient.newHttpClient()
                    .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new IOException("Brevo error " + res.statusCode() + ": " + res.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Brevo request interrupted");
        }
    }

    private static void sendScript(String to, String subject, String html) throws IOException {
        String body = "{\"secret\":" + q(scriptSecret) + ",\"to\":" + q(to) + ",\"subject\":" + q(subject)
                + ",\"html\":" + q(html) + ",\"name\":" + q(fromName) + "}";
        try {
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(scriptUrl))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .header("content-type", "text/plain; charset=utf-8")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            java.net.http.HttpResponse<String> res = java.net.http.HttpClient.newBuilder()
                    .followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build()
                    .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            String out = res.body() == null ? "" : res.body().trim();
            if (res.statusCode() / 100 != 2 || !out.equals("ok"))
                throw new IOException("Apps Script error " + res.statusCode() + ": " + (out.length() > 200 ? out.substring(0, 200) : out));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Apps Script request interrupted");
        }
    }

    public static void send(String to, String subject, String html) throws IOException {
        if (usesScript()) { sendScript(to, subject, html); return; }
        if (usesBrevo()) { sendBrevo(to, subject, html); return; }
        try (SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault().createSocket("smtp.gmail.com", 465)) {
            s.setSoTimeout(20000);
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter w = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
            expect(r, 220);
            cmd(w, r, "EHLO localhost", 250);
            cmd(w, r, "AUTH LOGIN", 334);
            cmd(w, r, b64(user), 334);
            cmd(w, r, b64(appPass), 235);
            cmd(w, r, "MAIL FROM:<" + user + ">", 250);
            cmd(w, r, "RCPT TO:<" + to + ">", 250);
            cmd(w, r, "DATA", 354);

            StringBuilder m = new StringBuilder();
            m.append("From: Commuter Route Guide <").append(user).append(">\r\n");
            m.append("To: <").append(to).append(">\r\n");
            m.append("Subject: =?UTF-8?B?").append(b64(subject)).append("?=\r\n");
            m.append("Date: ").append(ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME)).append("\r\n");
            m.append("MIME-Version: 1.0\r\n");
            m.append("Content-Type: text/html; charset=UTF-8\r\n");
            m.append("Content-Transfer-Encoding: base64\r\n\r\n");
            m.append(Base64.getMimeEncoder(76, "\r\n".getBytes()).encodeToString(html.getBytes(StandardCharsets.UTF_8)));
            m.append("\r\n.\r\n");
            w.write(m.toString());
            w.flush();
            expect(r, 250);
            cmd(w, r, "QUIT", 221);
        }
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void cmd(BufferedWriter w, BufferedReader r, String line, int code) throws IOException {
        w.write(line + "\r\n");
        w.flush();
        expect(r, code);
    }

    private static void expect(BufferedReader r, int code) throws IOException {
        String line;
        do {
            line = r.readLine();
            if (line == null) throw new IOException("SMTP connection closed");
        } while (line.length() > 3 && line.charAt(3) == '-');
        if (!line.startsWith(String.valueOf(code))) throw new IOException("SMTP error: " + line);
    }
}
