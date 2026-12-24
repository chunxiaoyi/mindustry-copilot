package claudectl;

/** Four sets of items or liquids for every tile, one for each side. Only the parts of a map where something was written take room. */
final class Sides{
    private final int w, h, cols;
    private final long[][] page;

    Sides(int w, int h){
        this.w = w;
        this.h = h;
        cols = (w + 15) >> 4;
        page = new long[cols * ((h + 15) >> 4)][];
    }

    void or(int x, int y, int d, long m){
        if(x < 0 || y < 0 || x >= w || y >= h) return;
        int i = (x >> 4) + (y >> 4) * cols;
        if(page[i] == null) page[i] = new long[1024];
        page[i][((x & 15) | (y & 15) << 4) << 2 | d] |= m;
    }

    long get(int x, int y, int d){
        if(x < 0 || y < 0 || x >= w || y >= h) return 0;
        long[] p = page[(x >> 4) + (y >> 4) * cols];
        return p == null ? 0 : p[((x & 15) | (y & 15) << 4) << 2 | d];
    }

    /** All sides but one together. @param not the side to leave out, anything else for none */
    long all(int x, int y, int not){
        if(x < 0 || y < 0 || x >= w || y >= h) return 0;
        long[] p = page[(x >> 4) + (y >> 4) * cols];
        if(p == null) return 0;
        long m = 0;
        for(int d = 0, i = ((x & 15) | (y & 15) << 4) << 2; d < 4; d++) if(d != not) m |= p[i | d];
        return m;
    }
}
