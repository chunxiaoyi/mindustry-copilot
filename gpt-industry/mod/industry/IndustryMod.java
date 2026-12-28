package industry;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.util.CommandHandler;
import arc.util.Log;
import java.util.Arrays;
import mindustry.game.EventType.*;
import mindustry.gen.Player;
import mindustry.mod.Mod;

import static mindustry.Vars.*;

/** Desktop entry point. v160.9 hides its chat fragment offline, so slash opens a local prompt. */
public final class IndustryMod extends Mod {
    private final SwarmCommand session = new SwarmCommand();

    @Override public void registerClientCommands(CommandHandler commands) {
        if (commands.getCommandList().contains(c -> c.text.equalsIgnoreCase("swarm"))) return;
        commands.<Player>register("swarm", "[mode]", SwarmCommand.HELP, (args, p) -> {
            if (p == null || net.client()) return;
            if (p == player && p.con == null) show(session.command(p, args));
            else if (net.server() && p.con != null && p.con.player == p && p.con.hasConnected
                    && !p.con.hasDisconnected && !p.con.kicked && p.con.isConnected())
                p.sendMessage(session.command(p, args));
        });
    }

    @Override public void init() {
        Events.run(Trigger.update, session::reconcile);
        Events.on(PlayerConnect.class, e -> session.reconcile());
        Events.on(PlayerConnectionConfirmed.class, e -> session.reconcile());
        Events.on(BlockBuildEndEvent.class, e -> {
            if (!e.breaking && e.unit != null) session.finished(e.unit.getPlayer());
        });
        // At PlayerLeave the connection and player are still visible in the engine.
        Events.on(PlayerLeave.class, e -> Core.app.post(session::reconcile));
        Events.run(Trigger.beforeGameUpdate, session::before);
        Events.run(Trigger.afterGameUpdate, session::after);
        Events.on(WorldLoadBeginEvent.class, e -> session.reset());
        Events.on(ResetEvent.class, e -> session.reset());
        Events.on(GameOverEvent.class, e -> session.reset());
        Events.on(HostEvent.class, e -> session.reset());
        if (!headless) Events.run(Trigger.update, this::prompt);
    }

    private void prompt() {
        if (net.active() || !state.isGame() || state.isEditor() || state.gameOver || ui == null
                || Core.scene.hasDialog() || Core.scene.hasKeyboard() || !Core.input.keyTap(KeyCode.slash)) return;
        var source = player;
        var tiles = world.tiles;
        ui.showTextInput("工业助手 · 本机", SwarmCommand.HELP, 32, "/", line -> {
            if (net.active() || world.tiles != tiles || source != player) return;
            String[] words = line.trim().split("\\s+");
            if (!"/swarm".equalsIgnoreCase(words[0])) show(SwarmCommand.HELP);
            else show(session.command(source, Arrays.copyOfRange(words, 1, words.length)));
        });
    }

    private void show(String text) {
        if (headless || ui == null) Log.info("[industry] @", text);
        else ui.showInfoToast(text, 5f);
    }
}
