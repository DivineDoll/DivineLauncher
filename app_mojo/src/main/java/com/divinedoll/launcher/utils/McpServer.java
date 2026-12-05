package com.divinedoll.launcher.utils;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

import com.divinedoll.launcher.BuildConfig;
import com.divinedoll.launcher.R;
import com.divinedoll.launcher.Tools;
import com.divinedoll.launcher.instances.Instance;
import com.divinedoll.launcher.instances.Instances;
import com.divinedoll.launcher.modding.modpacks.api.CommonApi;
import com.divinedoll.launcher.modding.modpacks.api.ModInstaller;
import com.divinedoll.launcher.modding.modpacks.models.Constants;
import com.divinedoll.launcher.modding.modpacks.models.ModDetail;
import com.divinedoll.launcher.modding.modpacks.models.ModItem;
import com.divinedoll.launcher.modding.modpacks.models.SearchFilters;
import com.divinedoll.launcher.modding.modpacks.models.SearchResult;
import com.divinedoll.launcher.prefs.LauncherPreferences;
import com.divinedoll.launcher.utils.lifecycle.ContextExecutor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small MCP server over HTTP (JSON-RPC, one POST per message).
 * It only listens on 127.0.0.1 and the path carries a secret token.
 * Anything that changes files asks for confirmation inside the launcher.
 */
public final class McpServer {
    public static final int PORT = 8765;
    public static final String PREF_ENABLED = "mcp_enabled";
    public static final String PREF_TOKEN = "mcp_token";
    private static final int MAX_BODY = 256 * 1024;

    private static McpServer sInstance;

    private final Context mContext;
    private final String mToken;
    private final ServerSocket mSocket;
    private final ExecutorService mPool = Executors.newCachedThreadPool();
    private CommonApi mApi;

    private McpServer(Context context, String token) throws Exception {
        mContext = context.getApplicationContext();
        mToken = token;
        mSocket = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
    }

    public static synchronized boolean running() {
        return sInstance != null;
    }

    public static synchronized void start(Context context) {
        if(sInstance != null) return;
        try {
            sInstance = new McpServer(context, token());
            McpServer server = sInstance;
            new Thread(server::acceptLoop, "mcp-server").start();
        } catch(Exception e) {
            sInstance = null;
        }
    }

    public static synchronized void stop() {
        if(sInstance == null) return;
        try {
            sInstance.mSocket.close();
        } catch(Exception ignored) {
        }
        sInstance.mPool.shutdownNow();
        sInstance = null;
    }

    public static void autoStart(Context context) {
        if(LauncherPreferences.DEFAULT_PREF.getBoolean(PREF_ENABLED, false)) start(context);
    }

    /** The secret part of the address, created the first time it is needed. */
    public static String token() {
        SharedPreferences p = LauncherPreferences.DEFAULT_PREF;
        String t = p.getString(PREF_TOKEN, null);
        if(t == null || t.length() < 24) {
            byte[] b = new byte[18];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for(byte x : b) sb.append(String.format("%02x", x));
            t = sb.toString();
            p.edit().putString(PREF_TOKEN, t).apply();
        }
        return t;
    }

    public static String localUrl() {
        return "http://127.0.0.1:" + PORT + "/mcp/" + token();
    }

    private void acceptLoop() {
        while(!mSocket.isClosed()) {
            try {
                Socket s = mSocket.accept();
                mPool.execute(() -> serve(s));
            } catch(Exception e) {
                if(mSocket.isClosed()) return;
            }
        }
    }

    // ---- HTTP ----

    private void serve(Socket s) {
        try(Socket socket = s) {
            socket.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int state = 0, c;
            while(state < 4 && (c = in.read()) != -1) {
                head.write(c);
                if(head.size() > 16384) return;
                if((c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3))) state++;
                else state = c == '\r' ? 1 : 0;
            }
            String[] lines = new String(head.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
            String[] req = lines[0].split(" ");
            if(req.length < 2) return;
            int length = 0;
            for(String l : lines) {
                if(l.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(l.substring(15).trim());
            }
            String path = req[1];
            int q = path.indexOf('?');
            if(q >= 0) path = path.substring(0, q);
            byte[] expected = ("/mcp/" + mToken).getBytes(StandardCharsets.UTF_8);
            if(!MessageDigest.isEqual(expected, path.getBytes(StandardCharsets.UTF_8))) {
                reply(out, 404, null);
                return;
            }
            if(!"POST".equals(req[0])) {
                reply(out, 405, null);
                return;
            }
            if(length <= 0 || length > MAX_BODY) {
                reply(out, 400, null);
                return;
            }
            byte[] body = new byte[length];
            int read = 0;
            while(read < length) {
                int n = in.read(body, read, length - read);
                if(n < 0) return;
                read += n;
            }
            JSONObject msg = new JSONObject(new String(body, StandardCharsets.UTF_8));
            JSONObject answer = handle(msg);
            if(answer == null) reply(out, 202, null);
            else reply(out, 200, answer.toString());
        } catch(Exception ignored) {
        }
    }

    private static void reply(OutputStream out, int code, String json) throws Exception {
        byte[] b = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 202 ? "Accepted" : code == 404 ? "Not Found" : code == 405 ? "Method Not Allowed" : "Bad Request";
        String h = "HTTP/1.1 " + code + " " + status + "\r\n"
                + (json == null ? "" : "Content-Type: application/json\r\n")
                + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.ISO_8859_1));
        out.write(b);
        out.flush();
    }

    // ---- JSON-RPC ----

    private JSONObject handle(JSONObject msg) throws Exception {
        String method = msg.optString("method");
        Object id = msg.opt("id");
        if(id == null) return null; // notifications get no answer
        JSONObject res = new JSONObject().put("jsonrpc", "2.0").put("id", id);
        try {
            switch(method) {
                case "initialize": {
                    JSONObject params = msg.optJSONObject("params");
                    String version = params == null ? "2025-03-26" : params.optString("protocolVersion", "2025-03-26");
                    return res.put("result", new JSONObject()
                            .put("protocolVersion", version)
                            .put("capabilities", new JSONObject().put("tools", new JSONObject()))
                            .put("serverInfo", new JSONObject().put("name", "divinelauncher").put("version", BuildConfig.VERSION_NAME)));
                }
                case "ping":
                    return res.put("result", new JSONObject());
                case "tools/list":
                    return res.put("result", new JSONObject().put("tools", tools()));
                case "tools/call": {
                    JSONObject params = msg.getJSONObject("params");
                    JSONObject args = params.optJSONObject("arguments");
                    if(args == null) args = new JSONObject();
                    JSONObject result = new JSONObject();
                    try {
                        String text = call(params.getString("name"), args);
                        result.put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", text)));
                    } catch(Exception e) {
                        result.put("isError", true).put("content", new JSONArray().put(
                                new JSONObject().put("type", "text").put("text", String.valueOf(e.getMessage()))));
                    }
                    return res.put("result", result);
                }
                default:
                    return res.put("error", new JSONObject().put("code", -32601).put("message", "Method not found"));
            }
        } catch(Exception e) {
            return res.put("error", new JSONObject().put("code", -32603).put("message", String.valueOf(e.getMessage())));
        }
    }

    private static JSONObject tool(String name, String description, String schemaProps, String required) throws Exception {
        JSONObject schema = new JSONObject("{\"type\":\"object\",\"properties\":" + schemaProps + "}");
        if(required != null) schema.put("required", new JSONArray(required));
        return new JSONObject().put("name", name).put("description", description).put("inputSchema", schema);
    }

    private JSONArray tools() throws Exception {
        String inst = "{\"instance\":{\"type\":\"string\",\"description\":\"Instance name. Default: the selected one\"}}";
        return new JSONArray()
                .put(tool("launcher_info", "Launcher version and the selected instance.", "{}", null))
                .put(tool("list_instances", "List the instances with their version id.", "{}", null))
                .put(tool("list_installed_mods", "List the files in the mods folder of an instance.", inst, null))
                .put(tool("read_log", "Last lines of the latest game log.", "{\"lines\":{\"type\":\"integer\",\"description\":\"How many lines, up to 400\"}}", null))
                .put(tool("search_mods", "Search Modrinth and CurseForge.",
                        "{\"query\":{\"type\":\"string\"},\"type\":{\"type\":\"string\",\"enum\":[\"mod\",\"modpack\",\"shader\",\"resourcepack\"]},\"mc_version\":{\"type\":\"string\"}}", "[\"query\"]"))
                .put(tool("install_mod", "Install a mod (with its required dependencies) into the selected instance. The user must approve in the launcher.",
                        "{\"source\":{\"type\":\"string\",\"enum\":[\"modrinth\",\"curseforge\"]},\"project_id\":{\"type\":\"string\"},\"type\":{\"type\":\"string\",\"enum\":[\"mod\",\"shader\",\"resourcepack\"]}}", "[\"source\",\"project_id\"]"))
                .put(tool("remove_mod", "Delete a .jar from the mods folder of the selected instance. The user must approve in the launcher.",
                        "{\"file\":{\"type\":\"string\"}}", "[\"file\"]"));
    }

    // ---- tools ----

    private CommonApi api() {
        if(mApi == null) {
            String key = BedrockContent.apiKey(mContext);
            mApi = new CommonApi(key == null || key.isEmpty() ? "DUMMY" : key);
        }
        return mApi;
    }

    private Instance findInstance(String name) throws Exception {
        if(name == null || name.isEmpty()) {
            Instance sel = Instances.loadSelectedInstance();
            if(sel == null) throw new Exception("No instance selected");
            return sel;
        }
        for(Instance i : Instances.loadAllInstances()) if(name.equals(i.name)) return i;
        throw new Exception("No instance named " + name);
    }

    private String call(String name, JSONObject a) throws Exception {
        switch(name) {
            case "launcher_info": {
                Instance sel = Instances.loadSelectedInstance();
                return "DivineLauncher " + BuildConfig.VERSION_NAME + " (code " + BuildConfig.VERSION_CODE + ")\nSelected instance: "
                        + (sel == null ? "none" : sel.name + " [" + sel.versionId + "]");
            }
            case "list_instances": {
                Instance sel = Instances.loadSelectedInstance();
                StringBuilder sb = new StringBuilder();
                for(Instance i : Instances.loadAllInstances()) {
                    sb.append(i.name).append(" | ").append(i.versionId)
                            .append(sel != null && i.name.equals(sel.name) ? " | selected" : "").append('\n');
                }
                return sb.length() == 0 ? "No instances" : sb.toString();
            }
            case "list_installed_mods": {
                Instance i = findInstance(a.optString("instance", null));
                File[] files = new File(i.getGameDirectory(), "mods").listFiles();
                if(files == null || files.length == 0) return "No mods in " + i.name;
                java.util.Arrays.sort(files);
                StringBuilder sb = new StringBuilder(i.name + ":\n");
                for(File f : files) sb.append(f.getName()).append(" (").append(f.length() / 1024).append(" KB)\n");
                return sb.toString();
            }
            case "read_log": {
                int n = Math.max(1, Math.min(400, a.optInt("lines", 150)));
                File log = new File(Tools.DIR_GAME_HOME, "latestlog.txt");
                if(!log.exists()) return "No log yet";
                java.util.ArrayDeque<String> lines = new java.util.ArrayDeque<>();
                try(java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(log), StandardCharsets.UTF_8))) {
                    String l;
                    while((l = br.readLine()) != null) {
                        lines.add(l);
                        if(lines.size() > n) lines.removeFirst();
                    }
                }
                String text = android.text.TextUtils.join("\n", lines);
                return text.length() > 30000 ? text.substring(text.length() - 30000) : text;
            }
            case "search_mods": {
                SearchFilters f = new SearchFilters();
                f.name = a.getString("query");
                f.projectType = a.optString("type", "mod");
                f.isModpack = "modpack".equals(f.projectType);
                f.mcVersion = a.optString("mc_version", null);
                SearchResult r = api().searchMod(f);
                if(r == null || r.results == null || r.results.length == 0) return "No results";
                StringBuilder sb = new StringBuilder();
                for(int i = 0; i < Math.min(10, r.results.length); i++) {
                    ModItem m = r.results[i];
                    sb.append(m.apiSource == Constants.SOURCE_CURSEFORGE ? "curseforge" : "modrinth")
                            .append(" | id=").append(m.id).append(" | ").append(m.title).append('\n');
                }
                return sb.toString();
            }
            case "install_mod": {
                String source = a.getString("source");
                int src = "curseforge".equals(source) ? Constants.SOURCE_CURSEFORGE : Constants.SOURCE_MODRINTH;
                String type = a.optString("type", "mod");
                Instance inst = findInstance(null);
                ModItem item = new ModItem(src, false, a.getString("project_id"), a.getString("project_id"), "", "");
                item.projectType = type;
                ModDetail detail = api().getModDetails(item);
                if(detail == null || detail.versionUrls == null || detail.versionUrls.length == 0) throw new Exception("No versions found");
                String gv = Modrinth.gameVersionOf(inst.versionId);
                int pick = 0;
                if(gv != null && detail.mcVersionNames != null) {
                    for(int i = 0; i < detail.mcVersionNames.length; i++) {
                        if(detail.mcVersionNames[i] != null && detail.mcVersionNames[i].contains(gv)) { pick = i; break; }
                    }
                }
                String shown = detail.versionNames != null && pick < detail.versionNames.length ? detail.versionNames[pick] : "?";
                if(!confirm("Install " + source + " project " + item.id + "\nVersion: " + shown + "\nInto: " + inst.name))
                    throw new Exception("The user did not approve");
                ModInstaller.installSingleMod(mContext, api(), detail, pick);
                return "Installing version " + shown + " into " + inst.name + ". Progress is in the Downloads screen.";
            }
            case "remove_mod": {
                String file = a.getString("file");
                if(file.contains("/") || file.contains("\\") || !file.endsWith(".jar")) throw new Exception("Give a plain .jar file name");
                Instance inst = findInstance(null);
                File target = new File(new File(inst.getGameDirectory(), "mods"), file);
                if(!target.isFile()) throw new Exception("No such file in " + inst.name);
                if(!confirm("Delete " + file + "\nFrom: " + inst.name)) throw new Exception("The user did not approve");
                if(!target.delete()) throw new Exception("Could not delete the file");
                return "Deleted " + file;
            }
            default:
                throw new Exception("Unknown tool " + name);
        }
    }

    /** Shows a dialog in the foreground activity and waits up to 90 seconds for the answer. */
    private boolean confirm(String message) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        ContextExecutor.executeActivity(activity -> new AlertDialog.Builder(activity)
                .setTitle(R.string.fork_mcp_confirm_title)
                .setMessage(message)
                .setPositiveButton(R.string.fork_mcp_allow, (d, w) -> { ok.set(true); latch.countDown(); })
                .setNegativeButton(android.R.string.cancel, (d, w) -> latch.countDown())
                .setOnCancelListener(d -> latch.countDown())
                .show());
        latch.await(90, TimeUnit.SECONDS);
        return ok.get();
    }
}
