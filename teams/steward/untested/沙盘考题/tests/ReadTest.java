package claudectl.chief;

import java.nio.file.*;
import java.util.*;

/** Prints what the reader makes of texts: each block of a file is "until;mark;askItem;askAmount" then order, notice, choices as verb|object|x|y|rot|info, blank line between blocks. */
public class ReadTest{
    public static void main(String[] a) throws Exception{
        var m = Class.forName("claudectl.trial.Sandbox").getDeclaredMethod("boot"); m.setAccessible(true); m.invoke(null);
        for(String block : Files.readString(Path.of(a[0])).split("\n\\s*\n")){
            String[] l = block.strip().split("\n");
            String[] h = l[0].split(";", -1);
            Sight s = new Sight();
            s.until = Integer.parseInt(h[0]); s.coreX = 40; s.coreY = 25;
            if(h[1].equals("1")){ s.markX = 30; s.markY = 25; }
            s.askItem = h[2].isEmpty() ? null : h[2]; s.askAmount = Integer.parseInt(h[3]);
            s.order = l[1]; s.notice = l.length > 2 && !l[2].equals("-") ? l[2] : "";
            s.choices = new ArrayList<>();
            for(int i = 3; i < l.length; i++){ String[] c = l[i].split("\\|", -1); s.choices.add(new Sight.Choice(c[0], c[1], Integer.parseInt(c[2]), Integer.parseInt(c[3]), Integer.parseInt(c[4]), c[5])); }
            System.out.println("== " + s.order + " // " + s.notice + "\n " + Reader.read(s).toString().replace("\n", "\n"));
        }
        System.exit(0);
    }
}
