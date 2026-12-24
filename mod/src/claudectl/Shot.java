package claudectl;

import arc.*;
import arc.files.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;
import mindustry.ui.*;

import static mindustry.Vars.*;

/** Screenshots of the match, optionally with a coordinate grid. */
public class Shot{
    static boolean grid;

    static void init(){
        Events.run(Trigger.postDraw, () -> {
            if(!grid || !state.isGame()) return;
            var cam = Core.camera;
            float x0 = cam.position.x - cam.width / 2, y0 = cam.position.y - cam.height / 2, x1 = x0 + cam.width, y1 = y0 + cam.height;
            Draw.proj(cam);
            Draw.sort(false);
            int st = cam.width / 8 > 120 ? 20 : 10;
            Lines.stroke(cam.width / 900f);
            Font font = Fonts.outline;
            float old = font.getData().scaleX;
            boolean ints = font.usesIntegerPositions();
            font.setUseIntegerPositions(false);
            font.getData().setScale(cam.width / 1800f);
            for(int tx = Mathf.ceil(x0 / 8 / st) * st; tx * 8 <= x1; tx += st){
                Draw.color(1f, 1f, 1f, 0.35f);
                Lines.line(tx * 8, y0, tx * 8, y1);
                font.setColor(Color.white);
                font.draw(tx + "", tx * 8 + 1, y0 + cam.height * 0.03f);
            }
            for(int ty = Mathf.ceil(y0 / 8 / st) * st; ty * 8 <= y1; ty += st){
                Draw.color(1f, 1f, 1f, 0.35f);
                Lines.line(x0, ty * 8, x1, ty * 8);
                font.setColor(Color.white);
                font.draw(ty + "", x0 + 2, ty * 8 + cam.height * 0.03f);
            }
            font.getData().setScale(old);
            font.setUseIntegerPositions(ints);
            Draw.reset();
            Draw.flush();
        });
    }

    static String clean(String name){
        String n = name.replaceAll("[^\\p{L}\\p{N}_-]", "_");
        if(n.isEmpty()) n = "shot";
        return n.length() > 60 ? n.substring(0, 60) : n;
    }

    /** @param zoom pixels per tile, 0 keeps the current zoom */
    static void take(Ctl.Batch b, String name, float wx, float wy, float zoom, boolean withGrid, boolean ui){
        Fi out = Http.folder().child("shots").child(clean(name) + ".png");
        out.parent().mkdirs();
        float oldT = renderer.targetscale, oldC = renderer.camerascale;
        boolean hud = mindustry.Vars.ui.hudfrag.shown;
        if(state.isGame()){
            Core.camera.position.set(wx, wy);
            control.input.panCamera(new arc.math.geom.Vec2(wx, wy));
            if(zoom > 0){
                renderer.minZoom = Math.min(renderer.minZoom, zoom / 8f);
                renderer.targetscale = renderer.camerascale = zoom / 8f;
            }
            if(!ui) mindustry.Vars.ui.hudfrag.shown = false;
            grid = withGrid;
        }
        int[] frames = {0};
        b.blocker = () -> {
            if(++frames[0] < 4) return false;
            ScreenUtils.saveScreenshot(out);
            b.print("screenshot " + out.absolutePath() + (state.isGame() ? " · centre " + (int)(Core.camera.position.x / 8) + "," + (int)(Core.camera.position.y / 8) + " · " + Strings.autoFixed(Core.camera.width / 8, 0) + "x" + Strings.autoFixed(Core.camera.height / 8, 0) + " tiles" : ""));
            grid = false;
            mindustry.Vars.ui.hudfrag.shown = hud;
            if(zoom > 0){
                renderer.targetscale = oldT;
                renderer.camerascale = oldC;
            }
            return true;
        };
    }
}
