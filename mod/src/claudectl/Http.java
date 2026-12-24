package claudectl;

import arc.*;
import arc.files.*;
import arc.util.*;
import mindustry.*;

import java.io.*;
import java.net.*;
import java.nio.charset.*;
import java.security.*;
import java.util.concurrent.*;

/**
 * Minimal HTTP server on the loopback address only. Every request needs the token that is written to
 * claude-control/connection.json in the game's data folder; requests that come from a web page
 * (Origin header) or that name another host are refused.
 */
public class Http{
    static final int maxBody = 1 << 20, maxLine = 8192;
    static ServerSocket server;
    static String token;

    static Fi folder(){
        Fi f = Vars.dataDirectory.child("claude-control");
        f.mkdirs();
        return f;
    }

    static synchronized void start(){
        if(server != null) return;
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder();
        for(byte b : raw) sb.append(String.format("%02x", b));
        token = sb.toString();

        int base = Core.settings.getInt("claudectl-port", 17300);
        for(int i = 0; i < 20 && server == null; i++){
            try{
                server = new ServerSocket(base + i, 16, InetAddress.getByName("127.0.0.1"));
            }catch(IOException ignored){
            }
        }
        if(server == null){
            Log.err("[claude-control] no free port from @ to @", base, base + 19);
            return;
        }
        Fi info = folder().child("connection.json");
        info.writeString("{\"port\":" + server.getLocalPort() + ",\"token\":\"" + token + "\"}");
        try{
            File f = info.file();
            f.setReadable(false, false);
            f.setReadable(true, true);
        }catch(Throwable ignored){
        }
        Log.info("[claude-control] listening on 127.0.0.1:@", server.getLocalPort());

        ServerSocket mine = server;
        Thread t = new Thread(() -> {
            while(!mine.isClosed()){
                try{
                    Socket s = mine.accept();
                    Thread c = new Thread(() -> handle(s), "claude-control-client");
                    c.setDaemon(true);
                    c.start();
                }catch(IOException e){
                    if(!mine.isClosed()) Log.err("[claude-control] accept failed: @", e.toString());
                }
            }
        }, "claude-control-server");
        t.setDaemon(true);
        t.start();
    }

    static synchronized void stop(){
        if(server == null) return;
        try{
            server.close();
        }catch(IOException ignored){
        }
        server = null;
        folder().child("connection.json").delete();
        Log.info("[claude-control] stopped listening");
    }

    static String readLine(InputStream in) throws IOException{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int c;
        while((c = in.read()) != -1 && c != '\n'){
            if(c != '\r') out.write(c);
            if(out.size() > maxLine) throw new IOException("line too long");
        }
        return out.toString("UTF-8");
    }

    static void handle(Socket s){
        try(Socket sock = s){
            sock.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            String[] req = readLine(in).split(" ");
            if(req.length < 2) return;
            String host = "", tok = "", origin = null;
            int len = 0, count = 0;
            for(String line; !(line = readLine(in)).isEmpty(); ){
                if(++count > 64) return;
                int c = line.indexOf(':');
                if(c < 0) continue;
                String k = line.substring(0, c).trim().toLowerCase(), v = line.substring(c + 1).trim();
                switch(k){
                    case "host" -> host = v;
                    case "x-token" -> tok = v;
                    case "origin" -> origin = v;
                    case "content-length" -> len = Strings.parseInt(v, -1);
                }
            }
            int port = sock.getLocalPort();
            if(origin != null || !(host.equals("127.0.0.1:" + port) || host.equals("localhost:" + port))){
                send(sock, 403, "refused: this port only talks to local tools, not to web pages\n");
                return;
            }
            if(token == null || !MessageDigest.isEqual(tok.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))){
                send(sock, 401, "refused: wrong token (see claude-control/connection.json in the game's data folder)\n");
                return;
            }
            if(len < 0 || len > maxBody){
                send(sock, 413, "refused: body too large\n");
                return;
            }
            byte[] body = new byte[len];
            for(int off = 0; off < len; ){
                int n = in.read(body, off, len - off);
                if(n < 0) return;
                off += n;
            }
            if(req[0].equals("POST") && req[1].equals("/run")){
                String text = new String(body, StandardCharsets.UTF_8).trim();
                if(text.matches("listen(\\s[^\\n;]*)?")){
                    //listening goes on beside the queue, so orders are never held up by it
                    Listen l;
                    try{
                        l = new Listen(text);
                    }catch(CmdError e){
                        send(sock, 200, "✗ " + text + "\n   " + e.getMessage() + "\n");
                        return;
                    }
                    Listen.incoming.add(l);
                    while(!l.done.await(250, TimeUnit.MILLISECONDS)) if(gone(sock, in)){
                        l.gone = true;
                        return;
                    }
                    send(sock, 200, l.out);
                    l.delivered = true;
                    return;
                }
                Ctl.Batch b = new Ctl.Batch(text);
                Ctl.submit(b);
                while(!b.done.await(250, TimeUnit.MILLISECONDS)) if(gone(sock, in)){
                    //nobody waits for the answer any more: what isn't done yet stays undone
                    b.gone = true;
                    return;
                }
                send(sock, 200, b.out.toString());
            }else if(req[0].equals("POST") && req[1].equals("/stop")){
                send(sock, 200, Ctl.requestStop());
            }else{
                send(sock, 404, "POST /run or /stop\n");
            }
        }catch(Throwable e){
            Log.debug("[claude-control] client: @", e.toString());
        }
    }

    /** True when the program that asked has ended or was killed. */
    static boolean gone(Socket s, InputStream in){
        try{
            s.setSoTimeout(1);
            return in.read() < 0;
        }catch(SocketTimeoutException e){
            return false;
        }catch(IOException e){
            return true;
        }
    }

    static void send(Socket s, int code, String text) throws IOException{
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        OutputStream o = s.getOutputStream();
        o.write(("HTTP/1.1 " + code + " X\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        o.write(b);
        o.flush();
    }
}
