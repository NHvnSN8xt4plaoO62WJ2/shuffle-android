package net.ftshuffle.app;

import android.app.*;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;

final class Library {
    private final Activity a;
    private final History h;
    private final Prefs p;
    private final Runnable updated;
    private static final int LIGHT=0xfff6f2ff, DIM=0xffc7c1d5, GREEN=0xff80e6ce;
    Library(Activity activity,History history,Runnable refresh){
        a=activity;h=history;p=new Prefs(a);updated=refresh;
    }
    private int dp(int d){return Math.round(d*a.getResources().getDisplayMetrics().density);}
    private LinearLayout column(){
        LinearLayout l=new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20),dp(10),dp(20),dp(14));
        return l;
    }
    private TextView line(LinearLayout l,String text,int size,int tint){
        TextView t=new TextView(a);
        t.setText(text);t.setTextColor(tint);t.setTextSize(size);
        t.setPadding(0,dp(8),0,dp(8));
        if(tint==GREEN)t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t,new LinearLayout.LayoutParams(-1,-2));
        return t;
    }
    private EditText input(LinearLayout l,String value,String hint,boolean numeric){
        EditText t=new EditText(a);
        t.setInputType(numeric?InputType.TYPE_CLASS_NUMBER:
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        t.setMaxLines(numeric?1:4);
        t.setText(value);t.setHint(hint);t.setTextSize(16);t.setTextColor(LIGHT);
        t.setSaveEnabled(false);
        l.addView(t,new LinearLayout.LayoutParams(-1,-2));
        return t;
    }
    private Switch option(LinearLayout l,String label,boolean checked){
        Switch sw=new Switch(a);
        sw.setText(label);sw.setTextSize(15);sw.setTextColor(LIGHT);
        sw.setMinHeight(dp(52));sw.setChecked(checked);sw.setSwitchPadding(dp(10));
        l.addView(sw,new LinearLayout.LayoutParams(-1,-2));return sw;
    }
    private AlertDialog.Builder dialog(String title,LinearLayout content){
        ScrollView scroll=new ScrollView(a);scroll.addView(content);
        return new AlertDialog.Builder(a).setTitle(title).setView(scroll);
    }
    private int minutes(EditText t){
        String s=t.getText().toString().trim();
        if(s.isEmpty())return 0;
        try{int v=Integer.parseInt(s);if(v>=0&&v<=1440)return v;}catch(NumberFormatException ignored){}
        t.setError("Enter a value from 0 to 1440 minutes.");t.requestFocus();return -1;
    }
    AlertDialog settings(){
        LinearLayout l=column();
        line(l,"Uploaded",15,GREEN);
        int[] days={0,7,30,90};
        Spinner age=new Spinner(a);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Any time, newer first","Last 7 days","Last 30 days","Last 90 days"});
        age.setAdapter(adapter);
        for(int i=0;i<days.length;i++)if(days[i]==p.age())age.setSelection(i);
        l.addView(age,new LinearLayout.LayoutParams(-1,dp(48)));
        line(l,"Length in minutes",15,GREEN);
        LinearLayout row=new LinearLayout(a);l.addView(row,new LinearLayout.LayoutParams(-1,-2));
        EditText min=input(row,p.min()==0?"":""+p.min(),"Min",true);
        EditText max=input(row,p.max()==0?"":""+p.max(),"Max",true);
        for(EditText t:new EditText[]{min,max})t.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        line(l,"Leave either field blank for no limit.",13,DIM);
        line(l,"Tags",15,GREEN);
        line(l,"Separate tags with commas. Use the same names as on FapTap.",14,DIM);
        EditText likes=input(l,p.likes(),"Preferred tags",false);
        EditText avoid=input(l,p.avoid(),"Excluded tags",false);
        line(l,"Recommendations",15,GREEN);
        Switch variety=option(l,"Vary creators",p.variety());
        Switch learned=option(l,"Use watch time",p.learned());
        line(l,"Player",15,GREEN);
        Switch autoplay=option(l,"Autoplay when Handy is ready",p.autoplay());
        line(l,"Starts the video and the connected device when you open a video or switch to another one.",13,DIM);
        Switch clean=option(l,"Show only the player",p.clean());
        Switch next=option(l,"Open next video when this one ends",p.next());
        Switch reconnect=option(l,"Reconnect Handy automatically",p.reconnect());
        Switch warm=option(l,"Preload the next two players",p.preload());
        line(l,"Preloading uses extra data while the player is open.",13,DIM);
        Switch csv=option(l,"Retry HTTP 400 with Handy hosting",p.retryCsv());
        line(l,"If Handy rejects a script link, upload only the sync CSV to Handy. Anyone with the temporary link can read the CSV until it expires.",13,DIM);
        AlertDialog d=dialog("Settings",l).setNegativeButton("Cancel",null)
                .setPositiveButton("Save",null).show();
        d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            int lo=minutes(min),hi=minutes(max);
            if(lo<0||hi<0)return;
            if(hi>0 && hi<lo){max.setError("Maximum must be at least the minimum.");max.requestFocus();return;}
            String plus=likes.getText().toString().trim(),minus=avoid.getText().toString().trim();
            if(!Collections.disjoint(Prefs.tags(plus),Prefs.tags(minus))){
                avoid.setError("Remove tags that appear in both lists.");avoid.requestFocus();return;
            }
            p.store.edit().putInt("age",days[age.getSelectedItemPosition()]).putInt("min",lo).putInt("max",hi)
                .putString("likes",plus).putString("avoid",minus).putBoolean("variety",variety.isChecked())
                .putBoolean("learned",learned.isChecked()).putBoolean("clean",clean.isChecked())
                .putBoolean("autoplay",autoplay.isChecked())
                .putBoolean("auto",next.isChecked()).putBoolean("preload",warm.isChecked())
                .putBoolean("reconnect",reconnect.isChecked()).putBoolean("retryCsv",csv.isChecked()).apply();
            h.refilter();Picker.resetCatalog();d.dismiss();updated.run();
        });
        return d;
    }
    void favorites(Consumer<String> open){
        LinearLayout l=column();
        List<Clip> items=h.favorites();
        if(items.isEmpty())line(l,"Double-tap the video or tap the heart to save it here.",16,DIM);
        AlertDialog d=dialog("Favorites",l).setNegativeButton("Close",null).create();
        for(Clip c:items){
            TextView t=line(l,(c.title.isEmpty()?"Video "+c.id:c.title)+(h.blocked(c.id)?" · blocked":""),16,LIGHT);
            t.setMinHeight(dp(56));t.setGravity(Gravity.CENTER_VERTICAL);t.setMaxLines(3);
            t.setOnClickListener(v->{
                String[] choices=h.blocked(c.id)?new String[]{"Remove from favorites"}:
                        new String[]{"Open","Remove from favorites"};
                new AlertDialog.Builder(a).setItems(choices,(x,i)->{
                    if(choices.length==2 && i==0){d.dismiss();open.accept(c.id);}
                    else {if(h.favorite(c.id))h.toggleFavorite(c.id);l.removeView(t);updated.run();if(l.getChildCount()==0)d.dismiss();}
                }).show();
            });
        }
        d.show();
    }
    void blocked(){
        LinearLayout l=column();
        line(l,"Tap a creator or video to unblock it.",14,DIM);
        for(boolean authors:new boolean[]{true,false}){
            List<String> ids=h.banned(authors);
            line(l,(authors?"Creators":"Videos")+" · "+ids.size(),15,GREEN);
            for(String id:ids){
                Clip c=authors?null:h.clip(id);
                TextView t=line(l,c==null||c.title.isEmpty()?(authors?"Creator ":"Video ")+id:c.title,15,LIGHT);
                t.setMinHeight(dp(48));t.setGravity(Gravity.CENTER_VERTICAL);
                t.setOnClickListener(v->new AlertDialog.Builder(a).setMessage("Unblock this item?")
                    .setNegativeButton("Cancel",null).setPositiveButton("Unblock",(x,i)->{
                        h.unban(id,authors);Picker.resetCatalog();l.removeView(t);updated.run();
                    }).show());
            }
        }
        dialog("Blocklist",l).setNegativeButton("Done",null).show();
    }
}
