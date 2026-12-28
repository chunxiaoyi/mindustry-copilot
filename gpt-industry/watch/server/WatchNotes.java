import arc.files.Fi;
import mindustry.gen.*;
import mindustry.io.SaveIO;
import java.nio.file.*;
import java.io.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static mindustry.Vars.*;

/** A local bookmark captures the world before waiting for text. Never reads desktop pixels. */
final class WatchNotes {
    Player author;
    int done;
    private int resume, target, pending;
    private Path save;
    private String key, info, id;
    void begin(SpectatorHost h,Player p,float x,float y,String message){
        if(author!=null){p.sendMessage("有一条标记正在等留言");return;}
        var t=world.tileWorld(x,y);
        if(t==null){p.sendMessage("请指向地图内的格子");return;}
        resume=h.speed;target=h.target;pending=h.pending;h.gear(0);
        id=java.util.UUID.randomUUID().toString();
        key=String.format(java.util.Locale.ROOT,"%04d-R%03d-%s",done+1,h.round,id.substring(0,8));
        save=Path.of("feedback",key+".msav");
        try{
            Files.createDirectories(save.getParent());
            Fi fi=new Fi(save.toFile());
            SaveIO.write(fi);
            if(!SaveIO.isSaveValid(fi))throw new IOException("invalid save");
        }catch(Exception e){
            restore(h);p.sendMessage("保存失败，详见本局日志");e.printStackTrace();return;
        }
        var m=h.maps.get(h.slot);
        info="{\"id\":"+LiveDesk.q(id)+",\"sequence\":"+(done+1)+",\"game\":"+LiveDesk.q(SpectatorHost.version)+
            ",\"round\":"+h.round+",\"slot\":"+h.slot+",\"sha\":"+LiveDesk.q(m.sha())+
            ",\"tick\":"+(long)state.tick+",\"seed\":"+SpectatorHost.seed+",\"physics\":"+SpectatorHost.physics+
            ",\"x\":"+t.x+",\"y\":"+t.y+",\"block\":"+LiveDesk.q(t.block().name)+
            ",\"seats\":"+h.seats+",\"speed\":"+resume+",\"screenshot\":false,\"stock\":"+LiveDesk.stocks();
        author=p;
        if(message!=null && !message.isBlank())finish(h,message);
        else p.sendMessage("[accent]已暂停并保存 "+t.x+","+t.y+"。输入说明后回车，单发 1 跳过，/bug 直接收件。");
    }
    private void restore(SpectatorHost h){h.gear(resume);h.pending=pending;h.target=target;}
    void finish(SpectatorHost h,String message){
        if(author==null)return;
        String json=info+",\"message\":"+LiveDesk.q(message)+",\"skipped\":"+message.equals("1")+"}";
        var part=save.resolveSibling(key+".part");
        var zip=save.resolveSibling(key+".zip");
        try{
            try(var out=new ZipOutputStream(Files.newOutputStream(part,StandardOpenOption.CREATE_NEW))){
                out.putNextEntry(new ZipEntry("mark.json"));out.write(json.getBytes(UTF_8));out.closeEntry();
                out.putNextEntry(new ZipEntry("feedback.txt"));out.write(message.getBytes(UTF_8));out.closeEntry();
                out.putNextEntry(new ZipEntry("world.msav"));Files.copy(save,out);out.closeEntry();
                out.putNextEntry(new ZipEntry("orders.txt"));out.write(String.join("\n",h.orders).getBytes(UTF_8));out.closeEntry();
            }
            Files.move(part,zip,StandardCopyOption.ATOMIC_MOVE);
            done++;System.out.println("FEEDBACK "+zip);
            author.sendMessage("[accent]已保存 #"+done+" · 第 "+h.round+" 局");
            Files.deleteIfExists(save);
        }catch(Exception e){
            System.err.println("FEEDBACK_FAILED "+json);e.printStackTrace();
            author.sendMessage("打包异常，原始记录留在观战目录");
        }finally{author=null;restore(h);}
    }
}
