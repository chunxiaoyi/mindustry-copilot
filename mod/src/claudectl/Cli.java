package claudectl;

import java.io.*;
import java.net.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;

/**
 * Command line without Python: java -jar claude-control.jar status
 * Doesn't touch any game class, so it runs with nothing but a Java runtime.
 */
public class Cli{
    static Path dataDir(){
        String v = System.getenv("MDT_DATA");
        if(v != null && !v.isEmpty()) return Paths.get(v);
        //the jar normally lies in <data>/mods, so the data folder is next to it
        try{
            Path jar = Paths.get(Cli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path up = jar.getParent() == null ? null : jar.getParent().getParent();
            if(up != null && Files.exists(up.resolve("claude-control").resolve("connection.json"))) return up;
        }catch(Exception ignored){
        }
        v = System.getenv("MINDUSTRY_DATA_DIR");
        if(v != null && !v.isEmpty()) return Paths.get(v);
        String os = System.getProperty("os.name").toLowerCase(), home = System.getProperty("user.home");
        if(os.contains("win")) return Paths.get(System.getenv().getOrDefault("APPDATA", home), "Mindustry");
        if(os.contains("mac")) return Paths.get(home, "Library", "Application Support", "Mindustry");
        return Paths.get(System.getenv().getOrDefault("XDG_DATA_HOME", home + "/.local/share"), "Mindustry");
    }

    public static void main(String[] args) throws Exception{
        //Java would send orders a second time when the game ends in the middle of one
        System.setProperty("sun.net.http.retryPost", "false");
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
        Path data = dataDir();
        List<String> a = new ArrayList<>(Arrays.asList(args));
        if(a.size() > 1 && a.get(0).equals("--data")){
            data = Paths.get(a.get(1));
            a = a.subList(2, a.size());
        }
        if(!a.isEmpty() && a.get(0).equals("--start")){
            System.exit(start(data, out));
            return;
        }
        String path = "/run", body;
        if(!a.isEmpty() && a.get(0).equals("--stop")){
            path = "/stop";
            body = "";
        }else if(!a.isEmpty() && a.get(0).equals("--file")){
            body = new String(Files.readAllBytes(Paths.get(a.get(1))), StandardCharsets.UTF_8);
            if(body.startsWith("\uFEFF")) body = body.substring(1);
        }else if(!a.isEmpty()) body = String.join(" ", a);
        else body = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);

        System.exit(send(data, path, body, out));
    }

    /** Starts the game next to the data folder without a console, waits until it answers, stops waiting when it has ended. */
    static int start(Path data, PrintStream out) throws Exception{
        data = data.toAbsolutePath().normalize();
        String j = System.getenv("MDT_JAR");
        Path game = j != null && !j.isEmpty() ? Paths.get(j) : data.getParent().resolve("Mindustry.jar");
        if(!Files.exists(game)){
            out.println("\u2717 there is no " + game + ", put the 160.9 Mindustry.jar there");
            return 2;
        }
        Path info = data.resolve("claude-control").resolve("connection.json"), log = data.resolve("game.log");
        if(Files.exists(info)){
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            if(send(data, "/run", "status", new PrintStream(b, true, "UTF-8")) == 0){
                out.print("already running\n" + b.toString("UTF-8"));
                return 0;
            }
            //left over from a game that was killed
            Files.deleteIfExists(info);
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(ProcessHandle.current().info().command().orElse("java"));
        if(System.getProperty("os.name").toLowerCase().contains("mac")) cmd.add("-XstartOnFirstThread");
        cmd.add("-jar");
        cmd.add(game.toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(data.getParent().toFile());
        pb.environment().put("MINDUSTRY_DATA_DIR", data.toString());
        pb.redirectErrorStream(true);
        pb.redirectOutput(log.toFile());
        Process p = pb.start();
        p.getOutputStream().close();
        for(int i = 0; i < 180; i++){
            Thread.sleep(500);
            if(Files.exists(info) && send(data, "/run", "status", new PrintStream(new ByteArrayOutputStream())) == 0) return send(data, "/run", "status", out);
            if(!p.isAlive()){
                out.println("\u2717 the game ended right after starting (code " + p.exitValue() + "). End of " + log + ":");
                List<String> l = Files.readAllLines(log, StandardCharsets.ISO_8859_1);
                for(String x : l.subList(Math.max(0, l.size() - 15), l.size())) out.println("  " + x);
                return 2;
            }
        }
        out.println("\u2717 the game is running but its mod didn't answer within 90 s, see " + log);
        return 2;
    }

    static int send(Path data, String path, String body, PrintStream out) throws Exception{
        Path info = data.resolve("claude-control").resolve("connection.json");
        if(!Files.exists(info)){
            out.println("the game isn't running with the claude-control mod (no " + info + "). Start it with: mdt --start");
            return 2;
        }
        String json = new String(Files.readAllBytes(info), StandardCharsets.UTF_8);
        int port = Integer.parseInt(json.replaceAll(".*\"port\":(\\d+).*", "$1"));
        String token = json.replaceAll(".*\"token\":\"([0-9a-f]+)\".*", "$1");

        int code;
        String text;
        try{
            HttpURLConnection c = (HttpURLConnection)new URL("http://127.0.0.1:" + port + path).openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("X-Token", token);
            c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            code = c.getResponseCode();
            InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
            text = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }catch(ConnectException e){
            out.println("the game isn't running (nothing answers on its port). Start it with: mdt --start");
            return 2;
        }catch(IOException e){
            out.println("\u2717 the game ended before it answered");
            return 2;
        }
        out.print(text);
        out.flush();
        return code != 200 || text.contains("\u2717") ? 1 : 0;
    }
}
