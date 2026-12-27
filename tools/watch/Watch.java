import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Starts the 160.9 servers that 对局.txt names, each of them can go to every map of 地图.txt (/map 7 in the chat), for people to join and watch. In the chat: /speed 8 changes gear, /to 20 runs ahead to wave 20. Closing the window stops them. */
public class Watch{
    static int available(int first){
        for(int port=first;port>0 && port<=65535 && port<=first+20;port++){
            try(var tcp=new java.net.ServerSocket(port);var udp=new java.net.DatagramSocket(port)){
                return port;
            }catch(IOException busy){
                // Mindustry needs both transports. Never probe an existing session by joining it.
            }
        }
        return -1;
    }

    public static void main(String[] a) throws Exception{
        Path home = Path.of("").toAbsolutePath(), jar = home.resolve("server-release.jar"), mod;
        // Optional machine-local settings. Do not copy private libraries into the kit.
        Properties local = new Properties();
        Path settings = home.resolve("watch.properties");
        if(Files.isRegularFile(settings)){
            try(var in = Files.newBufferedReader(settings)){ local.load(in); }
        }
        boolean trace = Boolean.parseBoolean(local.getProperty("trace", "false"));
        boolean planned = Files.isRegularFile(home.resolve("watch-plan.json"));
        try(var l = Files.list(home)){
            var mods=l.filter(p -> p.getFileName().toString().matches("claude-control.*\\.jar")).toList();
            if(mods.size()!=1) throw new IOException("Expected one control mod");
            mod=mods.get(0);
        }
        List<Process> all = Collections.synchronizedList(new ArrayList<>());
        List<Process> servers = new ArrayList<>();
        Path notes = home.resolve("问题");
        Files.createDirectories(notes);
        pictures(home, notes, all);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> all.forEach(Process::destroyForcibly)));
        // Only project watch kits have this opt-in local collector. It has no game control channel.
        if(Files.isRegularFile(home.resolve("feedback.py")) && home.getFileName().toString().startsWith("观战-GPT-")){
            try{
                Process inbox = new ProcessBuilder("python", "-B", "-X", "utf8", "feedback.py", "watch")
                    .directory(home.toFile()).redirectErrorStream(true).redirectOutput(home.resolve("收件.log").toFile()).start();
                all.add(inbox);
                inbox.onExit().thenRun(() -> System.out.println("本机收件已停止，ZIP 仍保留，详见收件.log。"));
            }catch(IOException unavailable){
                System.out.println("本机收件器未启动，问题 ZIP 可稍后补收。");
            }
        }
        for(String line : Files.readAllLines(home.resolve("对局.txt"), StandardCharsets.UTF_8)){
            line = line.replace("\uFEFF", "").trim();
            if(line.isEmpty() || line.startsWith("#")) continue;
            String[] w = line.split("\\s+");
            boolean autoSwarm = w.length > 5 && w[5].equals("swarm=it");
            int firstPort=Integer.parseInt(w[0]),port=available(firstPort);
            if(port<0){
                System.out.println("从 " + firstPort + " 起没有空闲端口，这一场没开。");
                continue;
            }
            if(port!=firstPort) System.out.println("端口 " + firstPort + " 已占用，本场改用 " + port + "。");
            w[0]=Integer.toString(port);
            String instance = UUID.randomUUID().toString();
            Path d = home.resolve("运行").resolve(planned ? w[0]+"-"+instance : w[0]), bench = d.resolve("config/claude-control/bench");
            if(planned){
                Files.createDirectories(d);
                int exit=new ProcessBuilder("python","-B","-X","utf8","scenario.py",d.toString())
                    .directory(home.toFile()).inheritIO().start().waitFor();
                if(exit!=0) throw new IOException("Watch plan verification failed");
            }
            Files.createDirectories(d.resolve("config/mods")); Files.createDirectories(d.resolve("config/maps")); Files.createDirectories(bench);
            Files.copy(mod, d.resolve("config/mods/claude-control.jar"), StandardCopyOption.REPLACE_EXISTING);
            List<String[]> maps = new ArrayList<>();
            for(String l : Files.readAllLines(home.resolve("地图.txt"), StandardCharsets.UTF_8)) if(!(l = l.replace("\uFEFF", "").trim()).isEmpty() && !l.startsWith("#")) maps.add(l.split("\\s*\\|\\s*"));
            Files.copy(home.resolve("地图.txt"), d.resolve("maps.txt"), StandardCopyOption.REPLACE_EXISTING);
            StringBuilder list = new StringBuilder();
            int first = 0;
            for(int i = 0; i < maps.size(); i++){
                String[] m = maps.get(i);
                if(m[0].equals(w[1])) first = i;
                if(planned) continue;
                list.append("map ").append(m[2]).append(" survival 70 ").append(w[3]).append(" win=30")
                    .append(autoSwarm ? " swarm=it\n" : "\n");
                if(!m[3].equals("-")) try(ZipFile z = new ZipFile(jar.toFile()); InputStream in = z.getInputStream(z.getEntry("maps/serpulo/" + m[3] + ".msav"))){ Files.copy(in, d.resolve("config/maps/" + m[3] + ".msav"), StandardCopyOption.REPLACE_EXISTING); }
            }
            String name = planned ? maps.get(first)[0]+" 号" : maps.get(first)[1];
            if(!planned){
                Files.writeString(bench.resolve("list.txt"), list.toString());
                Files.writeString(bench.resolve("state"), "round=" + w[2] + "\nnext=" + first + "\n");
            }
            Path out = d.resolve("out.log");
            String library = System.getProperty("claudectl.localIndustry", local.getProperty("localIndustry", ""));
            if(!library.isBlank()) library = home.resolve(library).normalize().toString();
            String edition = w.length > 4 ? w[4] : home.getFileName().toString();
            String fuel = System.getProperty("claudectl.localFuel", local.getProperty("localFuel", ""));
            if(!fuel.isBlank()) fuel = home.resolve(fuel).normalize().toString();
            String catalog=System.getProperty("claudectl.catalog",local.getProperty("catalog", ""));
            if(!catalog.isBlank()) catalog=home.resolve(catalog).normalize().toString();
            var jobs=Arrays.asList(w[3].split("\\+"));
            List<String> command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dwatch.instance=" + instance,
                "-Xmx1100m", "-Dclaudectl.fast=true", "-Dclaudectl.booth=true", "-Dwatch.edition=" + edition));
            if(planned) command.addAll(Files.readAllLines(d.resolve("jvm.txt")));
            else command.addAll(List.of(
                "-Dclaudectl.batteryTrace=" + trace, "-Dclaudectl.industryTrace=" + trace, "-Dclaudectl.strategyTrace=" + trace,
                "-Dclaudectl.localIndustry=" + library, "-Dclaudectl.localFuel=" + fuel, "-Dclaudectl.catalog=" + catalog,
                "-Dclaudectl.localPlanning=" + (jobs.contains("econ") || jobs.contains("aura")),
                "-Dclaudectl.processorPower=" + jobs.contains("power")));
            command.addAll(List.of("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", home + File.pathSeparator + jar, "WatchServer"));
            Process p = new ProcessBuilder(command)
                .directory(d.toFile()).redirectErrorStream(true).redirectOutput(out.toFile()).start();
            all.add(p);
            servers.add(p);
            if(!await(p,out,"Server loaded")){
                System.out.println("服务端未载入，详见 " + out);
                if(p.isAlive()) p.destroyForcibly();
                continue;
            }
            Writer in = new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8);
            in.write("config port " + w[0] + "\nconfig name " + home.getFileName() + " " + name + (w[3].contains("skip") ? " 跳波" : "") + "\n"); in.flush();
            Thread.sleep(500);
            in.write("claude bench on\n"); in.flush();
            if(!await(p,out,"WATCH_READY " + instance + " " + port + "\n") ||
                planned && !await(p,out,"WATCH_TASK "+instance+" "+maps.get(first)[5]+"\n")){
                System.out.println("未能确认观战端口，详见 " + out);
                if(p.isAlive()) p.destroyForcibly();
                continue;
            }
            System.out.println("开好了  " + name + (w[3].contains("skip") ? "（跳波）" : "") + "   地址 127.0.0.1:" + w[0]
                + (autoSwarm ? "  自动协作" : ""));
        }
        System.out.println("\n打开游戏，加入游戏，添加服务器，填上面的地址。\n/swarm it 自动调人数，/swarm 4 四人协作，/swarm 1 单人，/swarm 查看人数。换图和重开按本包设置启动，自动协作会给真人留位。\n聊天里打 /speed 8 换挡（1 2 3 4 6 8 10 12 16 32 64），+ 和 - 可连发，++ 和 -- 跨两挡，+++ 和 --- 跨三挡，/speed 0 暂停，/to 20 快进到第 20 波。\n/maps 看有哪些图，/map 7 换到 7 号，/next 下一张，/again 重来。看到不对劲，鼠标指着按 P，再打一句话，每按一次 P 在「问题」文件夹里存一个文件，带截图。输了或赢了会自己换下一张。看够了关掉这个窗口就全停。");
        for(Process p : servers) p.waitFor();
    }

    static boolean await(Process process, Path log, String signal) throws Exception{
        for(int i=0; i<240 && process.isAlive(); i++){
            if(new String(Files.readAllBytes(log),StandardCharsets.UTF_8).replace("\r","").contains(signal)) return true;
            Thread.sleep(250);
        }
        return false;
    }

    /** A picture of the game's window for every note, taken by Windows itself. Only when the game is the window in front, nothing else of the screen. */
    static void pictures(Path home, Path notes, List<Process> all){
        Thread t = new Thread(() -> {
            try{
                String[] by = System.getProperty("watch.shot", "powershell -NoProfile -ExecutionPolicy Bypass -File ..\\shot.ps1").split(" ");
                Process p = new ProcessBuilder(by).directory(notes.toFile()).redirectErrorStream(true).redirectOutput(home.resolve("截图.log").toFile()).start();
                all.add(p);
                Writer in = new OutputStreamWriter(p.getOutputStream(), StandardCharsets.US_ASCII);
                while(p.isAlive()){
                    try(var l = Files.newDirectoryStream(notes, "*.shot")){
                        for(Path f : l){
                            if(!f.getFileName().toString().matches("(?:[0-9]+|[0-9a-f-]{36})\\.shot")) continue;
                            if(System.currentTimeMillis()-Files.getLastModifiedTime(f).toMillis() > 3000) continue;
                            in.write(f.getFileName().toString().replace(".shot", ".png") + "\n");
                            in.flush();
                            Files.deleteIfExists(f);
                        }
                    }
                    Thread.sleep(40);
                }
                System.out.println("截图程序没跑起来，问题照样能记，只是没有图。原因在 截图.log 里。");
            }catch(Exception e){
                System.out.println("截图用不了（" + e.getMessage() + "），问题照样能记，只是没有图。");
            }
        });
        t.setDaemon(true);
        t.start();
    }
}
