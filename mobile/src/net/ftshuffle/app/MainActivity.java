package net.ftshuffle.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;


public final class MainActivity extends Activity {
    private static final int INK=0xff13121c, DIM=0xffb5b3c5, LILAC=0xffc5adff, MINT=0xff80e6ce;
    private static final int MATCH=ViewGroup.LayoutParams.MATCH_PARENT, WRAP=ViewGroup.LayoutParams.WRAP_CONTENT;
    private QueueFiller filler;
    private boolean searching;
    private final Runnable timeout=()->{
        if(!searching)return;
        cancel();
        view(false,"Search timed out","Try fewer filters in Settings or check your connection to FapTap.","Try again");
    };
    private History history;
    private boolean resumed;
    private TextView title, body, count;
    private final TextView[] stats=new TextView[3];
    private Button action;
    private android.app.AlertDialog clearDialog;
    private ProgressBar spinner;

    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable s=new GradientDrawable();
        s.setColor(color);
        s.setCornerRadius(dp(radius));
        return s;
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView t=new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(2),1);
        return t;
    }
    private void gap(LinearLayout parent, int size, int weight) {
        parent.addView(new Space(this),new LinearLayout.LayoutParams(1,dp(size),weight));
    }

    private void stat(LinearLayout row,int index,String label,int color){
        if(index>0){
            View separator=new View(this);
            separator.setBackgroundColor(0xff393647);
            row.addView(separator,new LinearLayout.LayoutParams(dp(1),dp(32)));
        }
        LinearLayout cell=new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        stats[index]=text("0",25,color,true);
        stats[index].setFontFeatureSettings("'tnum'");
        cell.addView(stats[index]);
        gap(cell,4,0);
        TextView caption=text(label,13,DIM,false);
        caption.setMaxLines(1);
        caption.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        cell.addView(caption,new LinearLayout.LayoutParams(MATCH,dp(22)));
        row.addView(cell,new LinearLayout.LayoutParams(0,WRAP,1));
    }

    private enum Glyph { HEART, SLIDERS, BLOCK }

    private View icon(Glyph glyph){
        return new View(this){
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path=new Path();
            @Override protected void onDraw(Canvas c){
                c.scale(getWidth()/24f,getHeight()/24f);
                pen.setColor(glyph==Glyph.HEART?LILAC:glyph==Glyph.SLIDERS?MINT:DIM);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeCap(Paint.Cap.ROUND);
                pen.setStrokeJoin(Paint.Join.ROUND);
                pen.setStrokeWidth(1.8f);
                switch(glyph){
                    case HEART:
                        path.rewind();
                        path.moveTo(12,21);
                        path.cubicTo(10,19,2,14,2,8.5f);
                        path.cubicTo(2,3.3f,8,1,12,6);
                        path.cubicTo(16,1,22,3.3f,22,8.5f);
                        path.cubicTo(22,14,14,19,12,21);
                        c.drawPath(path,pen);
                        break;
                    case SLIDERS:
                        c.drawLine(2,7,5.5f,7,pen);
                        c.drawCircle(8.5f,7,3,pen);
                        c.drawLine(11.5f,7,22,7,pen);
                        c.drawLine(2,17,12.5f,17,pen);
                        c.drawCircle(15.5f,17,3,pen);
                        c.drawLine(18.5f,17,22,17,pen);
                        break;
                    case BLOCK:
                        c.drawCircle(12,12,9.5f,pen);
                        c.drawLine(5.3f,18.7f,18.7f,5.3f,pen);
                        break;
                }
            }
        };
    }

    private void item(LinearLayout menu,Glyph glyph,String label, Runnable open){
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18),dp(10),dp(16),dp(10));
        row.setMinimumHeight(dp(56));
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24c5adff),null,shape(Color.WHITE,16)));
        row.addView(icon(glyph),new LinearLayout.LayoutParams(dp(22),dp(22)));
        TextView name=text(label,16,Color.WHITE,true);
        name.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        name.setPadding(dp(14),0,dp(8),0);
        row.addView(name,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView arrow=text("›",24,DIM,false);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow);
        row.setOnClickListener(v->{
            if(searching)cancel();
            open.run();
        });
        menu.addView(row,new LinearLayout.LayoutParams(MATCH,WRAP));
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        history=new History(getApplicationContext(),"history.db");
        filler=new QueueFiller(this,this::takeNext);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(INK);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(22),dp(16),dp(22),dp(18));
        scroll.addView(page,new ScrollView.LayoutParams(MATCH,WRAP));
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand=text("Shuffle",26,Color.WHITE,true);
        brand.setLetterSpacing(-0.035f);
        bar.addView(brand);
        bar.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1));
        count=text("",13,MINT,true);
        count.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3380e6ce),shape(0xff20302f,30),null));
        count.setMinHeight(dp(48));
        count.setFocusable(true);
        count.setOnClickListener(v->confirmClear());
        count.setPadding(dp(14),dp(8),dp(14),dp(8));
        bar.addView(count);
        page.addView(bar,new LinearLayout.LayoutParams(MATCH,WRAP));
        gap(page,8,1);
        FrameLayout symbol=new FrameLayout(this);
        GradientDrawable ring=shape(INK,100);
        ring.setStroke(dp(1),0xff3d374f);
        symbol.setBackground(ring);
        ImageView icon=new ImageView(this);
        icon.setImageResource(R.drawable.shuffle);
        symbol.addView(icon,new FrameLayout.LayoutParams(dp(96),dp(96),Gravity.CENTER));
        spinner=new ProgressBar(this,null,android.R.attr.progressBarStyleLarge);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(LILAC));
        symbol.addView(spinner,new FrameLayout.LayoutParams(dp(96),dp(96),Gravity.CENTER));
        page.addView(symbol,new LinearLayout.LayoutParams(dp(96),dp(96)));
        gap(page,14,0);
        title=text("",29,Color.WHITE,true);
        title.setLetterSpacing(-0.03f);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(title);
        gap(page,8,0);
        body=text("",15,DIM,false);
        body.setMaxWidth(dp(345));
        page.addView(body);
        gap(page,20,0);
        action=new Button(this);
        action.setAllCaps(false);
        action.setTextSize(17);
        action.setLetterSpacing(0);
        action.setStateListAnimator(null);
        action.setMinHeight(dp(58));
        action.setPadding(dp(12),dp(12),dp(12),dp(12));
        action.setOnClickListener(v->{ if(!searching) search(); else cancel(); });
        page.addView(action,new LinearLayout.LayoutParams(MATCH,WRAP));
        gap(page,24,1);
        LinearLayout metrics=new LinearLayout(this);
        metrics.setGravity(Gravity.CENTER_VERTICAL);
        stat(metrics,0,"Watched",MINT);
        stat(metrics,1,"Skipped",LILAC);
        stat(metrics,2,"Failed",Color.WHITE);
        page.addView(metrics,new LinearLayout.LayoutParams(MATCH,WRAP));
        gap(page,22,1);
        LinearLayout menu=new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setBackground(shape(0xff211f2e,22));
        menu.setPadding(0,dp(3),0,dp(3));
        item(menu,Glyph.HEART,"Favorites",()->library().favorites(this::openFavorite));
        item(menu,Glyph.SLIDERS,"Settings",()->library().settings());
        item(menu,Glyph.BLOCK,"Blocklist",()->library().blocked());
        page.addView(menu,new LinearLayout.LayoutParams(MATCH,WRAP));
        gap(page,18,1);
        TextView hint=text("Swipe up for next, down for previous.\nDouble-tap to save a favorite.",13,DIM,false);
        hint.setLineSpacing(dp(5),1);
        page.addView(hint);
        setContentView(scroll);
        idle();
    }

    private Library library(){return new Library(this,history,this::idle);}

    private void view(boolean busy,String heading,String message,String label) {
        title.setText(heading);
        body.setText(message);
        action.setText(label);
        action.setTextColor(busy?Color.WHITE:INK);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x35ffffff),
                shape(busy?0xff39354c:LILAC,20),null));
        spinner.setVisibility(busy?View.VISIBLE:View.GONE);
    }
    private void confirmClear(){
        if(searching || history.count()==0 || (clearDialog!=null && clearDialog.isShowing()))return;
        History selected=history;
        clearDialog=new android.app.AlertDialog.Builder(this)
            .setTitle("Clear watch history?")
            .setMessage("This resets your stats and lets videos appear again. Your favorites, blocklist, queue and Handy key will stay on this device.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Clear history",(dialog,which)->{
                selected.clearSeen();
                Picker.resetCatalog();
                idle();
            }).show();
    }
    private void idle() {
        long n=history.count();
        long[] totals=history.stats();
        for(int i=0;i<stats.length;i++)stats[i].setText(Long.toString(totals[i]));
        count.setText("Opened · "+n+(n>0?"  ›":""));
        count.setContentDescription("Opened "+n+(n>0?". Clear watch history":""));
        count.setEnabled(n>0);
        int ready=history.ready();
        int days=new Prefs(this).age();
        String scope=days==0?"Newer first":days==7?"Last 7 days":"Last "+days+" days";
        view(false,n==0?"Random video":"No repeats",
            ready>0?scope+"  ·  Queue "+ready+" of "+History.CAPACITY:
            scope+"  ·  Video and script checks",
            n==0?"Shuffle videos":"Open next video");
    }
    private void cancel() {
        searching=false;
        action.removeCallbacks(timeout);
        filler.stop();
        idle();
    }
    private void search(){
        if(!resumed || searching)return;
        searching=true;
        count.setEnabled(false);
        view(true,"Finding a video","Checking up to four videos at a time…","Cancel");
        action.postDelayed(timeout,45000);
        filler.start();
        takeNext();
    }
    private void takeNext(){
        if(!searching || !resumed || isFinishing())return;
        String id=history.take();
        if(id==null){
            if(QueueFiller.limited()){
                cancel();
                view(false,"Checks paused","FapTap is limiting requests. Try again in two minutes.","Try again");
            }
            return;
        }
        searching=false;
        action.removeCallbacks(timeout);
        openViewer(id,true,true);
    }
    private void openFavorite(String id){
        if(!resumed || isFinishing() || history.blocked(id))return;
        // A saved item remains playable even when the automatic picker has already seen it.
        boolean added=!history.seen(id) && history.remember(id);
        openViewer(id,false,added);
    }
    private void openViewer(String id,boolean fromQueue,boolean added){
        try {
            startActivityForResult(new Intent(this,ViewerActivity.class).putExtra("selected",id),8);
        } catch(RuntimeException e) {
            filler.stop();
            if(added)history.rollback(id);
            if(fromQueue)history.offer(id);
            idle();
            view(false,"Could not open the player","Check Android System WebView and the free space on your device.","Try again");
            return;
        }
        idle();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==8) idle();
    }
    @Override protected void onResume(){
        super.onResume();
        resumed=true;
    }
    @Override protected void onPause(){ resumed=false; if(searching)cancel(); else filler.stop(); super.onPause(); }
    @Override protected void onDestroy(){
        if(clearDialog!=null)clearDialog.dismiss();
        filler.stop();
        history.close();
        super.onDestroy();
    }
}
