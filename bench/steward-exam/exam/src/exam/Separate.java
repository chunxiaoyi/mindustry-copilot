package exam;
import arc.*;
import arc.backend.headless.*;
import arc.util.*;
import mindustry.*;
import mindustry.net.Net;
import mindustry.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
/**
 * The Answer JVM owns no examiner world. It receives visible snapshots over stdin
 * and returns only an integer. Evaluates cooperative submissions, not hostile code.
 */
public final class Separate implements Answer {
    static Process child;
    static ObjectOutputStream out;
    static DataInputStream in;
    private Exam e;
    Separate(String className) throws IOException {
        if(child!=null)return;
        String bin=Path.of(System.getProperty("java.home"),"bin","java").toString();
        child=new ProcessBuilder(bin,"-Xmx256m","-Dfile.encoding=UTF-8","-Duser.home="+System.getProperty("user.home"),
            "-Djava.io.tmpdir="+System.getProperty("java.io.tmpdir"),"-cp",System.getProperty("java.class.path"),
            "exam.Separate", className).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        out=new ObjectOutputStream(new BufferedOutputStream(child.getOutputStream()));out.flush();
        in=new DataInputStream(child.getInputStream());
        Runtime.getRuntime().addShutdownHook(new Thread(Separate::closeWorker));
    }
    static synchronized void closeWorker(){
        if(child==null)return;
        try{out.close();if(!child.waitFor(5,TimeUnit.SECONDS))child.destroyForcibly();}
        catch(Exception ex){child.destroyForcibly();}
        child=null;
    }
    public void begin(Exam e){this.e=e;send(true);}
    public void tick(){send(false);}
    private void send(boolean begin){
        try{
            out.writeBoolean(begin);
            if(begin){
                var a=e.ask;
                out.writeUTF(a.item()==null?"":a.item().name);out.writeInt(a.amount());
                out.writeInt(a.x());out.writeInt(a.y());
            }
            out.writeObject(e.desk.view);out.reset();out.flush();
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
            int spins=0;
            while(in.available()<4){
                if(!child.isAlive()||System.nanoTime()>=end)throw new IOException("answer worker timed out or exited");
                if(++spins>25)Thread.sleep(1);
            }
            int i=in.readInt();if(i!=-1)e.desk.submit(i);
        }catch(Exception ex){throw new IllegalStateException("answer failed",ex);}
    }
    public static void main(String[] args) throws Exception {
        var reply=new DataOutputStream(System.out);
        System.setOut(System.err);
        Log.level=Log.LogLevel.err;
        Vars.platform=new Platform(){};
        Vars.net=new Net(Vars.platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Main.boot();
                try(var data=new ObjectInputStream(new BufferedInputStream(System.in))){
                    Exam copy=null; Answer candidate=null;
                    while(true){
                        boolean newRun;
                        try{newRun=data.readBoolean();}catch(EOFException end){System.exit(0);return;}
                        String item="";int count=0,x=0,y=0;
                        if(newRun){item=data.readUTF();count=data.readInt();x=data.readInt();y=data.readInt();}
                        var view=(Desk.View)data.readObject();
                        if(newRun){
                            copy=new Exam(java.util.Map.of(),0);
                            copy.ask=new Exam.Ask(view.order(),item.isEmpty()?null:Vars.content.item(item),count,null,x,y,0,view.until());
                            candidate=(Answer)Class.forName(args[0]).getDeclaredConstructor().newInstance();
                        }
                        copy.tick=view.at();copy.desk=new Desk(view);
                        if(newRun)candidate.begin(copy);else candidate.tick();
                        reply.writeInt(copy.desk.selected);reply.flush();
                    }
                }catch(Throwable ex){ex.printStackTrace();System.exit(2);}
            }
        },0f,t->{t.printStackTrace();System.exit(1);});
    }
}
