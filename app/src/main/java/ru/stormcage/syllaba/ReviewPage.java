package ru.stormcage.syllaba;

import java.util.function.IntUnaryOperator;

/** Pick a visual row using the current layout, including wraps and variable line heights. */
final class ReviewPage {
    private ReviewPage() {}

    static int line(int from,int count,int height,boolean down,IntUnaryOperator top) {
        if(height<=0 || from<0 || from>=count) return -1;
        // Keep the row at the cursor visible on consecutive pages when possible.
        // Layout.getLineTop(count) is the bottom edge of the final row.
        int target=from;
        long edge=down ? (long)top.applyAsInt(from)+height : (long)top.applyAsInt(from+1)-height;
        int direction=down?1:-1;
        for(int next=from+direction;next>=0 && next<count;next+=direction) {
            boolean fits=down ? top.applyAsInt(next+1)<=edge : top.applyAsInt(next)>=edge;
            if(!fits) return target==from ? next : target;
            target=next;
        }
        return target;
    }
}
