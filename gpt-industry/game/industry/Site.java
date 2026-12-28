package industry;

import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import java.util.Objects;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.Tile;
import arc.math.geom.Point2;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.distribution.MassDriver.MassDriverBuild;
import java.util.Set;

import static mindustry.Vars.world;

/** Engine anchors. For even sizes the anchor is the lower left of the middle four cells. */
public record Site(Tile tile, Block block, int direction, Object config) {
    public Site(Tile tile, Block block, int direction) {
        this(tile, block, direction, null);
    }
    void occupy(Set<Tile> cells) {
        int lo = -(block.size - 1) / 2;
        for (int x = lo; x < lo + block.size; x++)
            for (int y = lo; y < lo + block.size; y++) cells.add(world.tile(tile.x + x, tile.y + y));
    }

    // Include every shared face, including the far edges of even-sized
    // drills. Diagonal neighbours cannot exchange items or liquids.
    void buffer(Set<Tile> cells) {
        occupy(cells);
        int lo=-(block.size-1)/2, hi=lo+block.size;
        for (int i=lo;i<hi;i++) {
            var left=world.tile(tile.x+lo-1,tile.y+i);
            var right=world.tile(tile.x+hi,tile.y+i);
            var bottom=world.tile(tile.x+i,tile.y+lo-1);
            var top=world.tile(tile.x+i,tile.y+hi);
            if (left!=null) cells.add(left);
            if (right!=null) cells.add(right);
            if (bottom!=null) cells.add(bottom);
            if (top!=null) cells.add(top);
        }
    }

    BuildPlan plan() {
        return new BuildPlan(tile.x, tile.y, direction, block, config);
    }

    Access.Check access(Access access) {
        var result=checkAccess(tile, block, access);
        return result.allowed() ? span(access) : result;
    }

    // The span was clear at survey time. Recheck it up to dispatch, including
    // a receiving pad another builder may have placed in an earlier segment.
    private Access.Check span(Access access) {
        if (!(block instanceof ItemBridge b) || !(config instanceof Point2 p)) return Access.OPEN;
        if ((p.x==0)==(p.y==0) || Math.abs((long)p.x)+Math.abs((long)p.y)>b.range)
            return new Access.Check(Access.State.FORBIDDEN,"invalid bridge span","change site");
        int dx=Integer.signum(p.x),dy=Integer.signum(p.y);
        for (int i=1;i<=Math.abs(p.x+p.y);i++) {
            Tile t=world.tile(tile.x+i*dx,tile.y+i*dy);
            if (t==null) return new Access.Check(Access.State.FORBIDDEN,"outside world","change site");
            var check=access.at(t);
            if (!check.allowed()) return check;
        }
        return Access.OPEN;
    }

    private static Access.Check checkAccess(Tile tile, Block block, Access access) {
        if (tile == null) return new Access.Check(Access.State.FORBIDDEN, "outside world", "change site");
        Access.Check result = Access.OPEN;
        int lo = -(block.size - 1) / 2;
        for (int i = lo; i < lo + block.size; i++) for (int j = lo; j < lo + block.size; j++) {
            Tile t = world.tile(tile.x + i, tile.y + j);
            if (t == null) return new Access.Check(Access.State.FORBIDDEN, "outside world", "change site");
            var check = access.at(t);
            if (check.state() == Access.State.FORBIDDEN) return check;
            if (check.state() == Access.State.UNKNOWN || result.allowed()) result = check;
        }
        return result;
    }

    boolean free(Team team, Access access) {
        return free(tile, block, direction, team, access) && span(access).allowed();
    }

    boolean empty() {
        int lo = -(block.size - 1) / 2;
        for (int i = lo; i < lo + block.size; i++) for (int j = lo; j < lo + block.size; j++) {
            Tile t = world.tile(tile.x + i, tile.y + j);
            if (t == null || t.block() != Blocks.air) return false;
        }
        return true;
    }

    static boolean free(Tile tile, Block block, int direction, Team team, Access access) {
        if (!checkAccess(tile, block, access).allowed() || block.isBanned() || !block.canBeBuilt()) return false;
        int lo = -(block.size - 1) / 2;
        for (int i = lo; i < lo + block.size; i++) for (int j = lo; j < lo + block.size; j++)
            if (world.tile(tile.x + i, tile.y + j).block() != Blocks.air) return false;
        return Build.validPlace(block, team, tile.x, tile.y, direction);
    }

    boolean installed(Team team) {
        var placed=tile.build;
        if (placed==null || placed.team!=team || placed.tile!=tile || tile.block()!=block ||
                block.rotate && placed.rotation!=direction) return false;
        if (config!=null) return Objects.equals(placed.config(),config);
        // Receivers have no outgoing link. In v160.9 config() still decodes
        // the -1 sentinel to a relative Point2, including on liquid bridges.
        if (placed instanceof ItemBridgeBuild bridge) return bridge.link==-1;
        if (placed instanceof MassDriverBuild driver) return driver.link==-1;
        return true;
    }

    @Override public String toString() {
        return block.name + "@" + tile.x + "," + tile.y + "/" + direction;
    }
}
