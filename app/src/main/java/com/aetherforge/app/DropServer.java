package com.aetherforge.app;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * A tiny web server for "Wi-Fi drop": while the drop screen is open, a phone or PC on the
 * same Wi-Fi opens the address shown in the headset and can send files and text to it, or
 * download files from the drop folder. It runs only while that screen is open, serves only
 * the one drop folder, and every request must carry the PIN shown in the headset.
 */
final class DropServer {
    interface Listener {
        void onFile(File file);
        void onText(String text);
    }

    private final File folder;
    private final String pin;
    private final Listener listener;
    /** Files and folders shared from elsewhere on the headset: offered as they are, nothing copied. */
    private final java.util.function.Supplier<java.util.List<File>> shared;
    private volatile ServerSocket server;
    private volatile String lastText = "";

    DropServer(File folder, String pin, Listener listener) {
        this(folder, pin, listener, java.util.ArrayList::new);
    }

    DropServer(File folder, String pin, Listener listener, java.util.function.Supplier<java.util.List<File>> shared) {
        this.folder = folder;
        this.pin = pin;
        this.listener = listener;
        this.shared = shared;
    }

    /** A shared item by its place in the list, or null. Only what is shared right now can be reached. */
    private File sharedItem(String index) {
        if (index == null || !index.matches("[0-9]{1,4}")) return null;
        java.util.List<File> list = shared.get();
        int i = Integer.parseInt(index);
        return i < list.size() && list.get(i).exists() ? list.get(i) : null;
    }

    /** Starts listening and returns the port. */
    int start() throws IOException {
        IOException last = null;
        for (int port = 8080; port < 8090; port++) {
            try {
                server = new ServerSocket(port);
                final ServerSocket current = server;
                Thread accept = new Thread(() -> {
                    while (!current.isClosed()) {
                        try {
                            Socket socket = current.accept();
                            Thread worker = new Thread(() -> handle(socket), "AetherForgeDropClient");
                            worker.setDaemon(true);
                            worker.start();
                        } catch (IOException ex) { break; }
                    }
                }, "AetherForgeDrop");
                accept.setDaemon(true);
                accept.start();
                return port;
            } catch (IOException ex) { last = ex; }
        }
        throw last == null ? new IOException("No free port.") : last;
    }

    void stop() {
        ServerSocket current = server;
        server = null;
        if (current != null) try { current.close(); } catch (IOException ignored) { }
    }

    private void handle(Socket socket) {
        try (Socket client = socket) {
            client.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(client.getInputStream(), 256 * 1024);
            OutputStream out = client.getOutputStream();
            // Request line and headers, up to the blank line.
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int matched = 0, b;
            while (matched < 4 && (b = in.read()) != -1) {
                head.write(b);
                matched = (b == (matched % 2 == 0 ? '\r' : '\n')) ? matched + 1 : (b == '\r' ? 1 : 0);
                if (head.size() > 32 * 1024) return;
            }
            String[] lines = new String(head.toByteArray(), StandardCharsets.UTF_8).split("\r\n");
            String[] request = lines[0].split(" ");
            if (request.length < 2) return;
            String method = request[0], target = request[1];
            long length = 0;
            for (String line : lines) {
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    try { length = Long.parseLong(line.substring(colon + 1).trim()); } catch (NumberFormatException ignored) { }
                }
            }
            String path = target, query = "";
            int mark = target.indexOf('?');
            if (mark >= 0) { path = target.substring(0, mark); query = target.substring(mark + 1); }
            Map<String, String> params = new HashMap<>();
            for (String pair : query.split("&")) {
                int equals = pair.indexOf('=');
                if (equals > 0) params.put(URLDecoder.decode(pair.substring(0, equals), "UTF-8"),
                        URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
            }
            if (!pin.equals(params.get("k"))) { reply(out, "403 Forbidden", "text/plain", "Open the full address shown in the headset.".getBytes(StandardCharsets.UTF_8)); return; }

            if (method.equals("GET") && path.equals("/")) {
                reply(out, "200 OK", "text/html; charset=utf-8", PAGE.replace("__PIN__", pin).getBytes(StandardCharsets.UTF_8));
            } else if (method.equals("GET") && path.equals("/list")) {
                StringBuilder json = new StringBuilder("[");
                File[] files = folder.listFiles();
                if (files != null) {
                    Arrays.sort(files, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
                    boolean first = true;
                    for (File file : files) {
                        boolean dir = file.isDirectory();
                        if ((!file.isFile() && !dir) || file.getName().endsWith(".part")) continue;
                        if (!first) json.append(',');
                        first = false;
                        json.append("{\"name\":\"").append(file.getName().replace("\\", "\\\\").replace("\"", "\\\""))
                                .append("\",\"size\":").append(dir ? folderSize(file, new int[]{0}) : file.length())
                                .append(",\"dir\":").append(dir).append('}');
                    }
                }
                java.util.List<File> links = shared.get();
                for (int i = 0; i < links.size(); i++) {
                    File file = links.get(i);
                    boolean dir = file.isDirectory();
                    if (!file.isFile() && !dir) continue;
                    if (json.length() > 1) json.append(',');
                    json.append("{\"name\":\"").append(file.getName().replace("\\", "\\\\").replace("\"", "\\\""))
                            .append("\",\"size\":").append(dir ? folderSize(file, new int[]{0}) : file.length())
                            .append(",\"dir\":").append(dir).append(",\"shared\":").append(i).append('}');
                }
                reply(out, "200 OK", "application/json; charset=utf-8", json.append(']').toString().getBytes(StandardCharsets.UTF_8));
            } else if (method.equals("GET") && path.equals("/text")) {
                reply(out, "200 OK", "text/plain; charset=utf-8", lastText.getBytes(StandardCharsets.UTF_8));
            } else if (method.equals("GET") && path.equals("/file")) {
                File file = params.containsKey("shared") ? sharedItem(params.get("shared")) : inFolder(params.get("name"));
                if (file == null || !file.isFile()) { reply(out, "404 Not Found", "text/plain", "Not found".getBytes(StandardCharsets.UTF_8)); return; }
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: " + file.length()
                        + "\r\nContent-Disposition: attachment; filename*=UTF-8''" + URLEncoder.encode(file.getName(), "UTF-8").replace("+", "%20")
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                try (FileInputStream input = new FileInputStream(file)) {
                    byte[] buffer = new byte[256 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) out.write(buffer, 0, count);
                }
                out.flush();
            } else if (method.equals("GET") && path.equals("/zip")) {
                // A folder, packed into one .zip while it is being sent: nothing extra is
                // written on the headset. Stored without compression, so it is quick.
                File dir = params.containsKey("shared") ? sharedItem(params.get("shared")) : inFolder(params.get("name"));
                if (dir == null || !dir.isDirectory()) { reply(out, "404 Not Found", "text/plain", "Not found".getBytes(StandardCharsets.UTF_8)); return; }
                String crlf = "\r\n";
                out.write(("HTTP/1.1 200 OK" + crlf + "Content-Type: application/zip"
                        + crlf + "Content-Disposition: attachment; filename*=UTF-8''" + URLEncoder.encode(dir.getName() + ".zip", "UTF-8").replace("+", "%20")
                        + crlf + "Connection: close" + crlf + crlf).getBytes(StandardCharsets.UTF_8));
                java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(out, 256 * 1024));
                zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
                File root = dir.getCanonicalFile();
                addToZip(zip, root, root.getParentFile().getPath().length() + 1, root.getPath() + File.separator, 0);
                zip.finish();
                zip.flush();
            } else if (method.equals("POST") && path.equals("/text")) {
                if (length < 0 || length > 200 * 1024) { reply(out, "413 Too Large", "text/plain", "Too long".getBytes(StandardCharsets.UTF_8)); return; }
                byte[] body = new byte[(int) length];
                int offset = 0, count;
                while (offset < body.length && (count = in.read(body, offset, body.length - offset)) > 0) offset += count;
                lastText = new String(body, 0, offset, StandardCharsets.UTF_8);
                listener.onText(lastText);
                reply(out, "200 OK", "text/plain", "ok".getBytes(StandardCharsets.UTF_8));
            } else if (method.equals("POST") && path.equals("/upload")) {
                File file = inFolder(params.get("name"));
                if (file == null || length <= 0) { reply(out, "400 Bad Request", "text/plain", "Bad name".getBytes(StandardCharsets.UTF_8)); return; }
                if (length + 64L * 1024L * 1024L > folder.getUsableSpace()) { reply(out, "507 Insufficient Storage", "text/plain", "Not enough space on the headset".getBytes(StandardCharsets.UTF_8)); return; }
                // Never overwrite: a second "game.apk" becomes "game (2).apk".
                String name = file.getName();
                int dot = name.lastIndexOf('.');
                for (int n = 2; file.exists() && n < 1000; n++)
                    file = new File(folder, dot > 0 ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot) : name + " (" + n + ")");
                File partial = new File(folder, file.getName() + ".part");
                long remaining = length;
                boolean complete = false;
                try (FileOutputStream output = new FileOutputStream(partial)) {
                    byte[] buffer = new byte[256 * 1024];
                    while (remaining > 0) {
                        int count = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (count < 0) break;
                        output.write(buffer, 0, count);
                        remaining -= count;
                    }
                    complete = remaining == 0;
                } finally {
                    if (!complete) partial.delete();
                }
                if (!complete || !partial.renameTo(file)) { partial.delete(); reply(out, "500 Error", "text/plain", "Upload interrupted".getBytes(StandardCharsets.UTF_8)); return; }
                listener.onFile(file);
                reply(out, "200 OK", "text/plain", "ok".getBytes(StandardCharsets.UTF_8));
            } else {
                reply(out, "404 Not Found", "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException ignored) { }
    }

    /** Adds a folder and everything under it to the zip, as "<folder>/<path inside>". */
    private static void addToZip(java.util.zip.ZipOutputStream zip, File directory, int cut, String rootPrefix, int depth) throws IOException {
        if (depth > 30) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        Arrays.sort(children);
        byte[] buffer = new byte[256 * 1024];
        for (File child : children) {
            File real = child.getCanonicalFile();
            if (!real.getPath().startsWith(rootPrefix)) continue; // a link pointing outside the folder
            String name = real.getPath().substring(cut).replace(File.separatorChar, '/');
            if (real.isDirectory()) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name + "/"));
                zip.closeEntry();
                addToZip(zip, real, cut, rootPrefix, depth + 1);
            } else if (real.isFile()) {
                java.util.zip.ZipEntry entry = new java.util.zip.ZipEntry(name);
                entry.setTime(real.lastModified());
                zip.putNextEntry(entry);
                try (FileInputStream input = new FileInputStream(real)) {
                    int count;
                    while ((count = input.read(buffer)) != -1) zip.write(buffer, 0, count);
                }
                zip.closeEntry();
            }
        }
    }

    /** Total size of a folder's files (counting stops after 20,000 files to stay quick). */
    private static long folderSize(File directory, int[] seen) {
        File[] children = directory.listFiles();
        if (children == null) return 0;
        long total = 0;
        for (File child : children) {
            if (seen[0] > 20000) break;
            if (child.isDirectory()) total += folderSize(child, seen);
            else { total += child.length(); seen[0]++; }
        }
        return total;
    }

    /** The named file inside the drop folder, or null when the name tries to point anywhere else. */
    private File inFolder(String name) {
        if (name == null) return null;
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.length() > 200 || name.endsWith(".part")) return null;
        return new File(folder, name);
    }

    private static void reply(OutputStream out, String status, String type, byte[] body) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static final String PAGE = "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1'><title>Aether Forge drop</title><style>"
            + "body{margin:0;font-family:system-ui,Segoe UI,Roboto,sans-serif;background:#08070d;color:#f5f2fb}"
            + ".w{max-width:760px;margin:0 auto;padding:24px 16px 60px}"
            + "h1{font-size:28px;margin:8px 0 4px;background:linear-gradient(90deg,#f5690a,#e23a88,#8c54ff,#2fc6ff);-webkit-background-clip:text;background-clip:text;color:transparent}"
            + "p{color:#a69fbc;margin:4px 0 18px}h2{font-size:16px;margin:26px 0 10px}"
            + "#z{border:2px dashed #4a4466;border-radius:18px;padding:38px 16px;text-align:center;background:#14121d;cursor:pointer}"
            + "#z.o{border-color:#f5690a;background:#1e1b2b}"
            + "button{background:linear-gradient(90deg,#f5690a,#e23a88);color:#fff;border:0;border-radius:12px;padding:11px 18px;font-size:15px;font-weight:600;cursor:pointer}"
            + "textarea{width:100%;box-sizing:border-box;min-height:90px;background:#14121d;color:#f5f2fb;border:1px solid #3a3552;border-radius:12px;padding:12px;font-size:15px}"
            + ".r{display:flex;align-items:center;gap:10px;background:#14121d;border:1px solid #2c2840;border-radius:12px;padding:10px 12px;margin-top:8px}"
            + ".r span{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.r small{color:#a69fbc}"
            + ".b{height:6px;background:#2c2840;border-radius:3px;margin-top:6px;overflow:hidden}.b i{display:block;height:6px;width:0;background:linear-gradient(90deg,#f5690a,#8c54ff)}"
            + "a{color:#2fc6ff;text-decoration:none}</style></head><body><div class='w'>"
            + "<h1>Aether Forge drop</h1><p>Send files and text to the headset over Wi-Fi. Keep the drop screen open in the headset.</p>"
            + "<div id='z'>Drop files here, or click to choose<input id='f' type='file' multiple hidden></div><div id='u'></div>"
            + "<h2>Send text to the headset</h2><textarea id='t' placeholder='Type or paste, then send. It lands in the headset clipboard.'></textarea>"
            + "<p style='margin-top:10px'><button id='s'>Send text</button> <small id='m'></small></p>"
            + "<h2>On the headset</h2><div id='l'></div></div><script>"
            + "const k='__PIN__',z=document.getElementById('z'),f=document.getElementById('f'),u=document.getElementById('u');"
            + "const sz=n=>n>1073741824?(n/1073741824).toFixed(2)+' GB':n>1048576?(n/1048576).toFixed(1)+' MB':Math.ceil(n/1024)+' KB';"
            + "function list(){fetch('/list?k='+k).then(r=>r.json()).then(a=>{document.getElementById('l').innerHTML=a.length?a.map(x=>"
            + "\"<div class='r'><span>\"+(x.shared!==undefined?'\uD83D\uDD17 ':'')+(x.dir?'\uD83D\uDCC1 ':'')+x.name.replace(/</g,'&lt;')+\"</span><small>\"+sz(x.size)+\"</small><a href='/\"+(x.dir?'zip':'file')+\"?k=\"+k+(x.shared!==undefined?\"&shared=\"+x.shared:\"&name=\"+encodeURIComponent(x.name))+\"'>\"+(x.dir?'Download as .zip':'Download')+\"</a></div>\").join(''):"
            + "\"<p>Nothing in the drop folder yet.</p>\"}).catch(()=>{})}"
            + "let q=[],busy=false;function next(){if(busy||!q.length)return;busy=true;const file=q.shift(),row=document.createElement('div');row.className='r';"
            + "row.innerHTML=\"<div style='flex:1;min-width:0'><span></span> <small></small><div class='b'><i></i></div></div>\";row.querySelector('span').textContent=file.name;"
            + "const info=row.querySelector('small'),bar=row.querySelector('i');info.textContent=sz(file.size);u.prepend(row);"
            + "const x=new XMLHttpRequest();x.open('POST','/upload?k='+k+'&name='+encodeURIComponent(file.name));"
            + "x.upload.onprogress=e=>{if(e.lengthComputable){bar.style.width=(100*e.loaded/e.total)+'%';info.textContent=sz(e.loaded)+' of '+sz(e.total)}};"
            + "x.onload=()=>{info.textContent=x.status==200?'Sent':'Failed: '+x.responseText;bar.style.width='100%';busy=false;list();next()};"
            + "x.onerror=()=>{info.textContent='Failed. Is the drop screen still open?';busy=false;next()};x.send(file)}"
            + "function add(fs){for(const a of fs)q.push(a);next()}z.onclick=()=>f.click();f.onchange=()=>{add(f.files);f.value=''};"
            + "z.ondragover=e=>{e.preventDefault();z.classList.add('o')};z.ondragleave=()=>z.classList.remove('o');"
            + "z.ondrop=e=>{e.preventDefault();z.classList.remove('o');add(e.dataTransfer.files)};"
            + "document.getElementById('s').onclick=()=>{const m=document.getElementById('m');fetch('/text?k='+k,{method:'POST',body:document.getElementById('t').value})"
            + ".then(r=>{m.textContent=r.ok?'Sent to the headset.':'Failed.'}).catch(()=>{m.textContent='Failed. Is the drop screen still open?'})};"
            + "list();setInterval(list,5000);</script></body></html>";
}
