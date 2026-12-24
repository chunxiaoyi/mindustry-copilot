package claudectl;
import java.io.*;
import java.util.*;
import static mindustry.Vars.*;
/**
 * Everything that went wrong once, run again. A line is what was wrong, then
 * mill <file or airN> <map> [options… base]: has to be planned and give 85 % of what the plan says, or
 * seed <number> <folder or air>: a run of Batch that has to come out good.
 * Files that aren't there are skipped. Cases [text]: only those that contain it
 */
public class Cases{
    static final String[][] list = {
        {"the receiving driver was no way in, twelve times no way for titanium", "mill " + System.getProperty("mc.real", "/build/real12") + "/1640523737818.msch littoralShipyard"},
        {"the closest relay places lay in a dead end, no room for relay drivers", "mill " + System.getProperty("mc.real", "/build/real12") + "/1640523737818.msch littoralShipyard near=230,250 r=30"},
        {"in the middle of a real base the stores have hardly a free side", "mill " + System.getProperty("mc.real", "/build/real12") + "/1640523737818.msch littoralShipyard base"},
        {"six presses on one belt, 28 % of what they could", "mill " + System.getProperty("mc.real", "/build/real12") + "/1638938283042.msch default/fork"},
        {"the pieces for more belts stood on the only way in for the water", "mill " + System.getProperty("mc.real", "/build/real12") + "/1638938283042.msch windsweptIslands"},
        {"two belts away from the end of a plastanium line carry 16 a second, not 20", "mill " + System.getProperty("mc.real", "/build/real12") + "/1638938283042.msch tarFields"},
        {"three belts were taken for 30 a second, the start of a plastanium line pauses after every load", "mill " + System.getProperty("mc.real", "/build/real12") + "/1638938283042.msch stainedMountains"},
        {"two belts into two sides of one bridge counted as twice what the bridge carries", "seed 33004 /root/w/deliver/D/prints"},
        {"driver in, driver out", "mill air0 windsweptIslands"},
        {"driver out with drivers for everything", "mill air2 default/veins by=driver"},
        {"a start with three belts", "mill air3 overgrowth"},
        {"a walled in start, and an end of a plastanium line", "mill air4 stainedMountains"},
    };

    public static void main(String[] a) throws Exception{
        Kit.lab = !Boolean.getBoolean("real");
        int good = 0, all = 0;
        StringBuilder out = new StringBuilder();
        for(String[] c : list){
            String[] w = c[1].split(" ");
            if(a.length > 0 && !(c[0] + c[1]).contains(a[0]) || w[w[0].equals("mill") ? 1 : 2].startsWith("/") && !new File(w[w[0].equals("mill") ? 1 : 2]).exists()) continue;
            all++;
            String r;
            try{
                if(w[0].equals("mill")){
                    StringBuilder o = new StringBuilder();
                    boolean base = false;
                    for(int i = 3; i < w.length; i++) if(w[i].equals("base")) base = true; else o.append(w[i]).append(' ');
                    float f = Mill.one(w[1], w[2], o.toString().trim(), base, false, Boolean.getBoolean("draw"), 180);
                    r = f < 0 ? "refused" : f < 0.85f ? "only " + Math.round(f * 100) + " %" : "";
                }else r = Batch.again(Long.parseLong(w[1]), w[2]);
            }catch(Throwable e){
                r = e.toString();
            }
            if(r.isEmpty()) good++;
            out.append(r.isEmpty() ? "ok   " : "FAIL ").append(c[1]).append(" (").append(c[0]).append(")").append(r.isEmpty() ? "" : " → " + r).append('\n');
        }
        System.out.println("\n" + out + good + " of " + all + " good");
        System.exit(0);
    }
}
