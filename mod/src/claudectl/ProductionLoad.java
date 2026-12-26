package claudectl;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.type.Item;

/** Rates are items per minute. A recipe has one operating fraction, shared
 * by its product and all its ingredients, including those paid by the core. */
final class ProductionLoad{
    private ProductionLoad(){}

    /** The connected machines and local ore set one ceiling. The outlet
     * and every input set independent ceilings, not successive penalties.
     * Only the first 'ready' feeds belong to the site under consideration. */
    static float fraction(EconPrint p,int from,float dug,float outlet,float belt,float[] feed,int ready){
        float run=Math.min(1f,dug);
        if(from>=0){
            var product=p.out.get(from);
            if(!(product.rate>0)) return 0;
            run=Math.min(run*Math.min(1f,product.share),Math.min(outlet,belt)/product.rate);
        }
        for(int i=0;i<p.in.size;i++){
            float demand=p.in.get(i).rate;
            if(!(demand>0)) return 0;
            run=Math.min(run,(i<ready ? Math.min(feed[i],belt) : belt)/demand);
        }
        return run>0 ? run : 0;
    }

    /** Rough bound before a site or a route is known. Attached factories
     * have their own unloaders and no single external belt. */
    static float output(EconPrint p,Item item,float belt){
        int from=p.out.indexOf(q->q.item==item);
        if(from<0 || p.trouble!=null) return p.rate.item[item.id];
        return p.out.get(from).rate*fraction(p,from,1f,belt,belt,null,0);
    }

    static float lane(float limit,Seq<BuildPlan> path){
        for(BuildPlan b:path) limit=Math.min(limit,EconBooks.carries(b.block));
        return limit;
    }
}
