package industry;

import java.util.*;

/** Placement of 2x2 plants in one quote. Two legal anchors compete exactly
 * when they are neighbours (including diagonals). Value is actual power/s.
 * Prefer fewer plants for equal total power, then concentrate it, so a hot
 * rectangle is tiled from its corners instead of split across cool edges. */
final class ThermalLayout {
    @FunctionalInterface interface Yield { double at(int x, int y); }

    private final Yield yield;
    private final Map<Cell,Double> chosen = new HashMap<>();
    private record Cell(int x, int y) {}

    ThermalLayout(Yield yield) {
        this.yield=yield;
    }

    /** Returns a positive quote only for anchors in a common disjoint layout.
     * The callback must be stable for the quote and return zero off the map
     * or for a footprint excluded by the caller's actual placement checks. */
    double output(int x, int y) {
        Cell start=new Cell(x,y);
        Double cached=chosen.get(start);
        if (cached!=null) return cached;

        var patch=new ArrayList<Cell>();
        visit(start,patch);
        if (patch.isEmpty()) return 0;
        int minX=x,maxX=x,minY=y,maxY=y;
        for (int i=0;i<patch.size();i++) {
            Cell c=patch.get(i);
            minX=Math.min(minX,c.x); maxX=Math.max(maxX,c.x);
            minY=Math.min(minY,c.y); maxY=Math.max(maxY,c.y);
            for (int dy=-1;dy<=1;dy++) for (int dx=-1;dx<=1;dx++) {
                int a=c.x+dx,b=c.y+dy;
                // Bound the live placement work on enormous heat fields.
                // Leave distant, untouched anchors for their own later query.
                if (patch.size()>=MAX_ANCHORS) break;
                visit(new Cell(a,b),patch);
            }
        }
        boolean flip=maxX-minX>maxY-minY;
        int width=1+Math.min(maxX-minX,maxY-minY), height=1+Math.max(maxX-minX,maxY-minY);
        Cell[][] rows=new Cell[height][width];
        for (Cell c:patch) {
            int dx=c.x-minX,dy=c.y-minY;
            rows[flip?dx:dy][flip?dy:dx]=c;
        }
        // Narrow frontier along the shorter dimension. Very wide fields
        // use separate strips and then fill any unblocked seam positions.
        var take=new ArrayList<Cell>();
        if (patch.size()!=width*height || !rectangle(rows,take)) {
            for (int left=0;left<width;left+=MAX_WIDTH+1)
                solve(rows,left,Math.min(MAX_WIDTH,width-left),take);
        }
        // All weights are positive. Every unchosen anchor in an exact
        // strip conflicts with one of its winners; claim clears it.
        for (Cell c:take) claim(c);
        for (int a=MAX_WIDTH;a<width;a+=MAX_WIDTH+1) for (Cell[] row:rows)
            if (row[a]!=null && chosen.get(row[a])>0) claim(row[a]);
        return chosen.get(start);
    }

    private void visit(Cell c,List<Cell> patch) {
        if (chosen.containsKey(c)) return;
        double v=yield.at(c.x,c.y);
        chosen.put(c,v>0?v:0d);
        if (v>0) patch.add(c);
    }

    private void claim(Cell c) {
        for (int dy=-1;dy<=1;dy++) for (int dx=-1;dx<=1;dx++)
            if (dx!=0 || dy!=0) chosen.put(new Cell(c.x+dx,c.y+dy),0d);
    }

    private static final int MAX_ANCHORS=768, MAX_WIDTH=11;

    // A strip of cold floor between hot islands can support partial plants.
    // Their overlapping anchors join physically independent deposits into
    // a single huge search. First lock any exact cover of a hot component:
    // all available heat, minimum station count, no cold tiles occupied.
    // The first uncovered cell in scan order forces its lower-left anchor.
    static final class Tiling {
        private final int width, height;
        private final int[] owner;

        Tiling(int w,int h,boolean[] hot,java.util.function.IntPredicate buildable) {
            width=w;
            height=h;
            owner=new int[w*h];
            Arrays.fill(owner,-1);
            var left=new BitSet(w*h);
            for (int i=0;i<hot.length;i++) if (hot[i]) left.set(i);
            int[] cells=new int[left.cardinality()];
            int[] moves={1,-1,w,-w};
            for (int start=left.nextSetBit(0);start>=0;start=left.nextSetBit(start+1)) {
                left.clear(start);
                cells[0]=start;
                int n=1;
                for (int i=0;i<n;i++) for (int d:moves) {
                    int a=cells[i], b=a+d;
                    if (b<0 || !left.get(b) || Math.abs(a%w-b%w)>1) continue;
                    left.clear(b);
                    cells[n++]=b;
                }
                if (n%4!=0) continue;
                Arrays.sort(cells,0,n);
                for (int i=0;i<n;i++) {
                    int a=cells[i];
                    if (owner[a]>=0) continue;
                    if (a%w+1==w || a+w+1>=w*h || !hot[a+1] || !hot[a+w] || !hot[a+w+1] ||
                            owner[a+1]>=0 || owner[a+w]>=0 || owner[a+w+1]>=0 || !buildable.test(a)) {
                        for (int j=0;j<n;j++) owner[cells[j]]=-1;
                        break;
                    }
                    owner[a]=owner[a+1]=owner[a+w]=owner[a+w+1]=a;
                }
            }
        }

        boolean allows(int x,int y) {
            if (x<0 || y<0 || x+1>=width || y+1>=height) return false;
            int a=x+y*width;
            if (owner[a]==a) return true;
            return owner[a]<0 && owner[a+1]<0 && owner[a+width]<0 && owner[a+width+1]<0;
        }
    }

    // A uniform rectangular heat patch, including partial border anchors,
    // has weights of the form a[x] * b[y]. Across any two consecutive
    // rows, the union of chosen columns is a nonadjacent set, so its
    // a-sum is at most the 1D optimum A. Row sums divided by A therefore
    // obey z[j]+z[j+1]<=1. Maximising their b-weight is the independent
    // set problem on a path. Its optimum B is attained at whole rows,
    // so taking the product of the two 1D solutions attains A*B.
    private boolean rectangle(Cell[][] rows,List<Cell> take) {
        double[] a=new double[rows[0].length], b=new double[rows.length];
        for (int i=0;i<a.length;i++) a[i]=chosen.get(rows[0][i]);
        for (int j=0;j<b.length;j++) {
            b[j]=chosen.get(rows[j][0]);
            for (int i=1;i<a.length;i++) if (a[0]*chosen.get(rows[j][i])!=a[i]*b[j]) return false;
        }
        var columns=path(a);
        for (Choice y=path(b);y.previous!=null;y=y.previous)
            for (Choice x=columns;x.previous!=null;x=x.previous) take.add(rows[y.bits][x.bits]);
        return true;
    }

    private static Choice path(double[] weights) {
        Choice prev=new Choice(0,0,0,0,null), best=prev;
        for (int i=0;i<weights.length;i++) {
            double v=weights[i];
            Choice take=new Choice(prev.power+v,prev.count+1,prev.squares+v*v,i,prev);
            prev=best;
            if (take.beats(best)) best=take;
        }
        return best;
    }

    private static final class Masks {
        final int[] bits;
        final int[][] compatible;
        Masks(int width) {
            bits=java.util.stream.IntStream.range(0,1<<width).filter(m->(m&(m<<1))==0).toArray();
            compatible=new int[bits.length][];
            for (int i=0;i<bits.length;i++) {
                int avoid=bits[i]|bits[i]<<1|bits[i]>>1;
                compatible[i]=java.util.stream.IntStream.range(0,bits.length)
                    .filter(j->(bits[j]&avoid)==0).toArray();
            }
        }
    }
    private static final Masks[] masks=new Masks[MAX_WIDTH+1];
    private record Choice(double power,int count,double squares,int bits,Choice previous) {
        boolean beats(Choice old) {
            if (old==null) return true;
            if (power!=old.power) return power>old.power;
            if (count!=old.count) return count<old.count;
            return squares>old.squares;
        }
    }

    // All possible non-touching anchors in this row. Only the preceding row
    // can overlap them, so one best prefix per previous mask suffices.
    private void solve(Cell[][] rows,int left,int width,List<Cell> take) {
        Masks m=masks[width];
        if (m==null) masks[width]=m=new Masks(width);
        Choice[] prev=new Choice[m.bits.length], next=new Choice[m.bits.length];
        prev[0]=new Choice(0,0,0,0,null);
        double[] values=new double[width];
        for (Cell[] row:rows) {
            int available=0;
            for (int i=0;i<width;i++) if (row[left+i]!=null) {
                available|=1<<i;
                values[i]=chosen.get(row[left+i]);
            }
            Arrays.fill(next,null);
            for (int i=0;i<m.bits.length;i++) {
                int bits=m.bits[i];
                if ((bits&available)!=bits) continue;
                Choice prefix=null;
                for (int j:m.compatible[i]) if (prev[j]!=null && prev[j].beats(prefix)) prefix=prev[j];
                double sum=prefix.power,squares=prefix.squares;
                for (int b=bits;b!=0;b&=b-1) {
                    double value=values[Integer.numberOfTrailingZeros(b)];
                    sum+=value;
                    squares+=value*value;
                }
                next[i]=new Choice(sum,prefix.count+Integer.bitCount(bits),squares,bits,prefix);
            }
            var tmp=prev; prev=next; next=tmp;
        }
        Choice best=null;
        for (Choice entry:prev) if (entry!=null && entry.beats(best)) best=entry;
        for (int y=rows.length-1;y>=0;y--,best=best.previous)
            for (int b=best.bits;b!=0;b&=b-1) take.add(rows[y][left+Integer.numberOfTrailingZeros(b)]);
    }
}
