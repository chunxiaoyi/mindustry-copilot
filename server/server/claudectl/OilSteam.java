package claudectl;

import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Small, local cold-start modules. Only the anchor, orientation and factory outlet
 * depend on the site. Never copy a processor or infer a fuel from the file name. */
final class OilSteam{
    private final Seq<Schematic> patterns=new Seq<>();
    private boolean loaded;
    private double retry;

    private void load(){
        loaded=true;
        String dir=System.getProperty("claudectl.localFuel","");
        if(dir.isBlank()) return;
        for(Fi file:new Fi(dir).list()){
            if(!file.extension().equals("msch") || file.length()>16384) continue;
            try{
                Schematic s=Schematics.read(file);
                if(s.width>12 || s.height>12 || s.tiles.size!=5 || s.tiles.contains(t -> t.config!=null)
                    || s.tiles.count(t -> t.block==Blocks.steamGenerator)!=1
                    || s.tiles.count(t -> t.block==Blocks.coalCentrifuge)!=1
                    || s.tiles.count(t -> t.block==Blocks.solarPanel)!=1
                    || s.tiles.count(t -> t.block==Blocks.mechanicalPump || t.block==Blocks.waterExtractor)!=2
                    || !s.tiles.contains(t -> t.block==Blocks.mechanicalPump)) continue;
                for(int r=0;r<4;r++){
                    // Schematics.rotate reuses its scratch schematic on subsequent calls.
                    patterns.add(new Schematic(s.tiles.map(Schematic.Stile::copy),new StringMap(),s.width,s.height));
                    s=Schematics.rotate(s,1);
                }
            }catch(Exception ignored){
                Auto.log("solo","fuel","unreadable local module skipped");
            }
        }
        patterns.sort(s -> s.width*s.height);
        Auto.log("solo","fuel","local cold-start placements including rotations: "+patterns.size);
    }

    private static boolean fits(BuildPlan p, Seq<BuildPlan> plans){
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                Tile t=world.tile(x,y);
                if(t==null || t.build!=null || t.drop()!=null && !t.drop().lowPriority ||
                    t.floor().attributes.get(Attribute.heat)>0 || Neck.exposed(x,y,0)) return false;
                if(p.block!=Blocks.mechanicalPump && t.floor().liquidDrop==Liquids.oil) return false;
            }
        return Plan.whyNot(p.block,p.x,p.y,p.rotation,plans)==null;
    }

    static boolean touches(BuildPlan a,BuildPlan b){
        int dx=Math.max(Plan.lo(a.block,a.x)-Plan.hi(b.block,b.x),Plan.lo(b.block,b.x)-Plan.hi(a.block,a.x));
        int dy=Math.max(Plan.lo(a.block,a.y)-Plan.hi(b.block,b.y),Plan.lo(b.block,b.y)-Plan.hi(a.block,a.y));
        return dx==1 && dy<=0 || dy==1 && dx<=0;
    }

    static boolean factory(int gx,int gy,Seq<BuildPlan> l,CoreBuild c){
        // Try both flush alignments on all free sides of the turbine.
        for(int d=0;d<4;d++) for(int k=0;k<2;k++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int x=gx+(dx==0?k:dx<0?-2:3),y=gy+(dy==0?k:dy<0?-2:3);
            var f=new BuildPlan(x,y,d,Blocks.airFactory,UnitTypes.mono);
            if(c.within(x*tilesize,y*tilesize,7*tilesize) || !fits(f,l) ||
                Plan.whyNot(Blocks.copperWall,x+dx*2,y+dy*2,0,l)!=null) continue;
            l.add(f);
            if(Gives.meets(l,true)==null) return true;
            l.pop();
        }
        // If the reservoir is cramped, span a short gap with a single node.
        if(Plan.available(Blocks.powerNode)!=null) return false;
        for(int d=0;d<4;d++) for(int k=0;k<2;k++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int a=gx+(dx==0?k:dx<0?-1:2), b=gy+(dy==0?k:dy<0?-1:2);
            var pole=new BuildPlan(a,b,0,Blocks.powerNode);
            if(!fits(pole,l)) continue;
            for(int r=3;r<=5;r++) for(int u=-r;u<=r;u++) for(int v=-r;v<=r;v++){
                if(Math.max(Math.abs(u),Math.abs(v))!=r || u*u+v*v>25) continue;
                int x=a+u,y=b+v;
                if(c.within(x*tilesize,y*tilesize,7*tilesize)) continue;
                var f=new BuildPlan(x,y,0,Blocks.airFactory,UnitTypes.mono);
                if(!fits(f,l)) continue;
                for(int dir=0;dir<4;dir++){
                    int ox=x+2*Geometry.d4x(dir), oy=y+2*Geometry.d4y(dir);
                    if(ox==a && oy==b || Plan.whyNot(Blocks.copperWall,ox,oy,0,l)!=null) continue;
                    pole.config=new Point2[]{new Point2(u,v)};
                    f.rotation=dir;
                    l.add(f,pole);
                    if(Gives.meets(l,true)==null) return true;
                    l.pop();
                    l.pop();
                    break;
                }
            }
        }
        return false;
    }

    Seq<BuildPlan> hangar(CoreBuild c){
        // A running team-owned grid with a usable outlet comes before a second station.
        for(Building b:c.team.data().buildings){
            if(b.block!=Blocks.steamGenerator || !Deed.holds(b) || !b.within(c,36*tilesize) ||
                b.power.graph.getLastPowerProduced()-b.power.graph.getLastPowerNeeded()<Blocks.airFactory.consPower.usage*1.5f) continue;
            Seq<BuildPlan> reuse=new Seq<>();
            if(factory(b.tile.x,b.tile.y,reuse,c)) return reuse;
        }
        if(!state.rules.schematicsAllowed || state.rules.solarMultiplier*(1+Attribute.light.env()-
            (state.rules.lighting?state.rules.ambientLight.a:0))<0.35f || !Plan.pays(Blocks.coalCentrifuge,1)) return null;
        if(state.tick<retry) return null;
        if(!loaded) load();
        if(patterns.isEmpty()) return null;
        Seq<Tile> oil=new Seq<>();
        for(int dx=-36;dx<=36;dx++) for(int dy=-36;dy<=36;dy++){
            Tile t=world.tile(c.tile.x+dx,c.tile.y+dy);
            if(t!=null && t.floor().liquidDrop==Liquids.oil && t.build==null && dx*dx+dy*dy<=1296) oil.add(t);
        }
        oil.sort(t -> t.dst2(c));
        oil.truncate(48);
        int matches=0;
        for(Schematic s:patterns){
            Slice.breathe();
            var cent=s.tiles.find(t -> t.block==Blocks.coalCentrifuge);
            var intake=s.tiles.find(t -> t.block==Blocks.mechanicalPump && t.x>=cent.x-1 && t.x<=cent.x+2 &&
                t.y>=cent.y-1 && t.y<=cent.y+2);
            if(intake==null) continue;
            outer: for(Tile t:oil){
                Seq<BuildPlan> l=new Seq<>();
                BuildPlan pump=null, water=null, centrifuge=null, gen=null, solar=null;
                for(var a:s.tiles){
                    BuildPlan p=new BuildPlan(t.x+a.x-intake.x,t.y+a.y-intake.y,a.rotation,a.block);
                    if(!fits(p,l)) continue outer;
                    l.add(p);
                    if(a==intake) pump=p;
                    else if(a.block==Blocks.mechanicalPump){
                        if(world.tile(p.x,p.y).floor().liquidDrop!=Liquids.water) continue outer;
                        water=p;
                    }else if(a.block instanceof SolidPump well){
                        if((well.baseEfficiency+well.sumAttribute(well.attribute,p.x,p.y)/4)*well.pumpAmount*60<6) continue outer;
                        water=p;
                    }else if(a.block==Blocks.steamGenerator) gen=p;
                    else if(a.block==Blocks.solarPanel) solar=p;
                    else centrifuge=p;
                }
                matches++;
                if(water==null || !touches(centrifuge,pump) || !touches(centrifuge,gen) ||
                    !touches(gen,water) || !touches(centrifuge,solar) || !factory(gen.x,gen.y,l,c)) continue;
                for(ItemStack k:Plan.cost(l).toSeq()) if(c.items.get(k.item)<k.amount+30) continue outer;
                return l;
            }
        }
        retry=state.tick+600;
        if(oil.any()) Auto.log("solo","fuel","oil sites "+oil.size+", fitting modules before factory "+matches);
        return null;
    }
}
