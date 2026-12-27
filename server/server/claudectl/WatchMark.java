package claudectl;

import arc.files.Fi;
import arc.util.serialization.JsonValue;
import arc.util.serialization.JsonWriter;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.UUID;
import static mindustry.Vars.state;

/** Only the observer owns these receipts. Never use player names or addresses for identity. */
final class WatchMark{
    final int number;
    final String token = UUID.randomUUID().toString();
    private final String at = Instant.now().toString();
    private final JsonValue data = new JsonValue(JsonValue.ValueType.object);
    boolean saveFailed;

    static int reserve(Fi dir, String edition, int previous) throws IOException{
        // Multiple JVMs share the directory. Keep the reservation even if a user moves the ZIP.
        Path slots = Files.createDirectories(dir.file().toPath().resolve(".slots"));
        for(int n = previous + 1; n > 0; n++){
            String prefix = edition + (n < 10 ? "0" : "") + n;
            if(dir.list(f -> f.getName().startsWith(prefix + "-")).length != 0) continue;
            try{
                Files.createFile(slots.resolve(prefix));
                return n;
            }catch(FileAlreadyExistsException busy){
                // Another match has this number.
            }
        }
        throw new IOException("No available mark number");
    }

    WatchMark(String match, String edition, int number, int x, int y, String speed){
        this.number = number;
        data.addChild("run_id", new JsonValue(match));
        data.addChild("mark_id", new JsonValue(token));
        data.addChild("release", new JsonValue(edition.isEmpty() ? "" : edition.substring(0, edition.length()-1)));
        data.addChild("number", new JsonValue(number));
        data.addChild("tick", new JsonValue((long)state.tick));
        JsonValue tile = new JsonValue(JsonValue.ValueType.array);
        tile.addChild(new JsonValue(x));
        tile.addChild(new JsonValue(y));
        data.addChild("tile", tile);
        data.addChild("speed", new JsonValue(speed));
        data.addChild("wave", new JsonValue(state.wave));
        data.addChild("map", new JsonValue(state.map == null ? "" : state.map.plainName()));
        data.addChild("build", new JsonValue(Bench.build()));
        data.addChild("seed", new JsonValue(Bench.seed()));
        data.addChild("seats", new JsonValue(Swarm.count()));
        data.addChild("automatic", new JsonValue(Swarm.automatic));
        data.addChild("mode", new JsonValue(Bench.now == null ? "" : Bench.now.text));
        if(Bench.now != null && Bench.now.audit.requested()){
            Bench.now.audit.sample("mark-"+token);
            data.addChild("audit",Bench.now.audit.facts());
            data.addChild("game_mode",new JsonValue(Bench.now.mode.name()));
            data.addChild("winWave",new JsonValue(state.rules.winWave));
            data.addChild("instance",new JsonValue(System.getProperty("watch.instance","")));
        }
    }

    void request(Fi dir){
        dir.child(token + ".shot").writeString("");
    }

    void write(Fi text, String note) throws IOException{
        var record = new JsonValue(JsonValue.ValueType.object);
        record.addChild("record_id", new JsonValue("mark-" + token));
        record.addChild("schema_version", new JsonValue(1));
        record.addChild("kind", new JsonValue("mark"));
        record.addChild("source", new JsonValue("player"));
        record.addChild("writer", new JsonValue("observer"));
        record.addChild("recorded_at", new JsonValue(at));
        data.addChild("note", new JsonValue(note));
        data.addChild("note_state", new JsonValue(note.isBlank() ? "empty" : note.trim().equals("1") ? "skipped" : "text"));
        data.addChild("save_failed", new JsonValue(saveFailed));
        record.addChild("data", data);
        Files.writeString(text.parent().child(text.nameWithoutExtension() + ".json").file().toPath(),
            record.toJson(JsonWriter.OutputType.json), StandardOpenOption.CREATE_NEW);
    }
}
