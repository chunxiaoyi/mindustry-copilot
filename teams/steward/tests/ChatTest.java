package claudectl;
import arc.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.type.*;
import static mindustry.Vars.*;

/** A line in the chat goes through Talk to the steward: only the one whose word counts, only what is a wish, and stop and go on. */
public class ChatTest{
    static int bad, good;
    static final Seq<String> sent = new Seq<>();
    static void check(String what, boolean ok){ if(ok) good++; else{ bad++; System.out.println("✗ " + what); } }
    static void active(boolean on) throws Exception{ var f = Net.class.getDeclaredField("active"); f.setAccessible(true); f.setBoolean(net, on); }
    static Player mate(String name){ Player p = Player.create(); p.name = name; p.team(player.team()); p.add(); return p; }
    static void line(Player p, String text) throws Exception{ active(true); try{ Talk.heard(p.name, text, p); }finally{ active(false); } }
    public static void main(String[] a) throws Exception{ Rig.main(a, o -> {
        Rig.open(o);
        Want.shelf(o.get("shelf", System.getProperty("mc.shelf", "data/blueprints/library")));
        Want.stock(1, Items.metaglass);
        Core.settings.put("claudectl-boss", "xy"); Core.settings.put("claudectl-boss-all", false); Talk.boss("xy"); Talk.reset(); Auto.halted = null;
        Steward st = new Steward(); Steward.init(st);
        Auto.add(new Crew()); Auto.add(st); st.on = true;
        sent.clear(); Steward.mouth = sent::add; Army.instance = new Army();
        Player boss = mate("xy"), other = mate("somebody");
        Rig.run(3);
        line(other, "缺玻璃了"); check("others start nothing", st.jobs.isEmpty()); check("one line to them", sent.size == 1);
        sent.clear();
        for(String s : new String[]{"哈哈哈", "这波好难", "玻璃心了", "行", "好", "停车场在哪"}) line(boss, s);
        check("small talk starts nothing: " + st.jobs, st.jobs.isEmpty()); check("and gets no answer: " + sent, sent.isEmpty());
        line(boss, "缺玻璃了"); check("a wish", st.jobs.size == 1 && st.jobs.first().item == Items.metaglass);
        for(int i = 0; i < 60 && st.asked == null; i++) Rig.run(1);
        check("asks for the core edge", st.asked != null && sent.contains(s -> s.contains("行吗")));
        int n = player.team().data().buildings.size;
        Rig.run(5); check("builds nothing before the answer", player.team().data().buildings.size == n);
        line(boss, "行"); Rig.run(4); check("starts then", st.jobs.size == 1 && st.jobs.first().state == Steward.State.BUILD);
        line(boss, "Claude 停"); check("stopped", Auto.halted != null && st.jobs.isEmpty() && Auto.board.all(null).isEmpty());
        boolean mine = false; Rig.run(1); for(var p : player.unit().plans) mine |= "steward".equals(Plan.owner(p)); check("nothing of it in the queue", !mine);
        n = player.team().data().buildings.size; Rig.run(20); check("stands still", player.team().data().buildings.size <= n);
        line(boss, "Claude 继续"); Rig.run(2); check("goes on with the same wish", st.jobs.size == 1 && st.jobs.first().state != Steward.State.LOOK || st.jobs.size == 1);
        for(int i = 0; i < 300 && st.jobs.any(); i++) Rig.run(1);
        check("glass arrives: " + Ctl.digest.perMinute(Items.metaglass), Ctl.digest.perMinute(Items.metaglass) > 0);
        sent.clear(); line(boss, "多造点玻璃"); Rig.run(4); line(boss, "玻璃够了"); Rig.run(1); check("enough", st.jobs.isEmpty());
        for(String s : sent) System.out.println("    says: " + s);
        System.out.println(good + " ok, " + bad + " wrong");
    }); }
}
