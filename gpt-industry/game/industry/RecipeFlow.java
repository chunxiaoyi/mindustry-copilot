package industry;

import java.util.*;

/** Nominal continuous flow for a single export. Same-output machines share
 * duty in proportion to installed speed. Power and routing are checked later. */
final class RecipeFlow<T> {
    record Plan<T>(T product, double rate, Map<T,Double> external, Map<T,Double> duty) {}
    private final Map<T,Double> capacity=new LinkedHashMap<>();
    private final Map<T,Map<T,Double>> inputs=new LinkedHashMap<>();

    void add(T product,double rate) {
        capacity.merge(Objects.requireNonNull(product),positive(rate),Double::sum);
    }

    void consumes(T product,T ingredient,double rate) {
        inputs.computeIfAbsent(product,k->new LinkedHashMap<>())
              .merge(Objects.requireNonNull(ingredient),positive(rate),Double::sum);
    }

    private static double positive(double n) {
        if (!(n>0 && Double.isFinite(n))) throw new IllegalArgumentException("invalid recipe rate");
        return n;
    }

    Plan<T> solve() {
        // Work back from one unit of final output. Accumulate all users of
        // a shared intermediate before allocating its production capacity.
        if (!capacity.keySet().containsAll(inputs.keySet()))
            throw new IllegalArgumentException("unknown consumer");
        var users=new LinkedHashMap<T,Integer>();
        for (var q:capacity.keySet()) users.put(q,0);
        for (var recipe:inputs.values()) for (var q:recipe.keySet())
            users.computeIfPresent(q,(k,n)->n+1);
        var ready=new ArrayDeque<T>();
        users.forEach((q,n)->{if(n==0) ready.add(q);});
        if (ready.size()!=1) throw new IllegalArgumentException("expected one export");
        T product=ready.getFirst();
        var needed=new LinkedHashMap<T,Double>();
        var duty=new LinkedHashMap<T,Double>();
        needed.put(product,1d);
        double rate=Double.POSITIVE_INFINITY;
        while (!ready.isEmpty()) {
            T q=ready.remove();
            double share=positive(needed.remove(q)/capacity.get(q));
            duty.put(q,share);
            rate=Math.min(rate,1/share);
            for (var e:inputs.getOrDefault(q,Map.of()).entrySet()) {
                T part=e.getKey();
                needed.merge(part,positive(e.getValue()*share),Double::sum);
                if (users.containsKey(part) && users.merge(part,-1,Integer::sum)==0) ready.add(part);
            }
        }
        if (duty.size()!=capacity.size()) throw new IllegalArgumentException("unresolved recipe cycle");
        double speed=positive(rate);
        needed.replaceAll((k,v)->positive(v*speed));
        duty.replaceAll((k,v)->Math.min(1,v*speed));
        return new Plan<>(product,speed,Map.copyOf(needed),Map.copyOf(duty));
    }
}
