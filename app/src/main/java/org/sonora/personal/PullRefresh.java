package org.sonora.personal;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * The page, pulled down to read it again. A drag that sets off sideways belongs to a row of cards and never
 * becomes a pull, however far it drifts down afterwards.
 */
final class PullRefresh extends SwipeRefreshLayout {
    private final int slop;
    private float downX,downY;
    private boolean sideways;
    PullRefresh(Context context){super(context);slop=ViewConfiguration.get(context).getScaledTouchSlop();}
    @Override public boolean onInterceptTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){downX=event.getX();downY=event.getY();sideways=false;}
        else if(action==MotionEvent.ACTION_MOVE&&!sideways){
            float across=Math.abs(event.getX()-downX),down=Math.abs(event.getY()-downY);
            if(across>slop&&across>down)sideways=true;
        }
        return !sideways&&super.onInterceptTouchEvent(event);
    }
}
