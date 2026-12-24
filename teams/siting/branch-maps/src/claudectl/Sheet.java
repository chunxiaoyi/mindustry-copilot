package claudectl;

import arc.util.*;

/** Something for every tile of a map; the parts where nothing is take no room. */
final class Sheet<T>{
    private final int w, h, cols;
    private final Object[][] page;

    Sheet(int w, int h){
        this.w = w;
        this.h = h;
        cols = (w + 15) >> 4;
        page = new Object[cols * ((h + 15) >> 4)][];
    }

    @SuppressWarnings("unchecked")
    @Nullable T get(int x, int y){
        if(x < 0 || y < 0 || x >= w || y >= h) return null;
        Object[] p = page[(x >> 4) + (y >> 4) * cols];
        return p == null ? null : (T)p[x & 15 | (y & 15) << 4];
    }

    void set(int x, int y, @Nullable T v){
        if(x < 0 || y < 0 || x >= w || y >= h) return;
        int i = (x >> 4) + (y >> 4) * cols;
        if(page[i] == null){
            if(v == null) return;
            page[i] = new Object[256];
        }
        page[i][x & 15 | (y & 15) << 4] = v;
    }
}
