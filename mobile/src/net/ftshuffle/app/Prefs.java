package net.ftshuffle.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

final class Prefs {
    static volatile boolean checks;
    final SharedPreferences store;
    Prefs(Context c){store=c.getSharedPreferences(checks?"phone-check-preferences":"preferences",Context.MODE_PRIVATE);}
    int age(){return store.getInt("age",0);}
    int min(){return store.getInt("min",0);}
    int max(){return store.getInt("max",0);}
    boolean variety(){return store.getBoolean("variety",true);}
    boolean learned(){return store.getBoolean("learned",true);}
    boolean next(){return store.getBoolean("auto",false);}
    boolean autoplay(){return store.getBoolean("autoplay",false);}
    boolean preload(){return store.getBoolean("preload",true);}
    boolean clean(){return store.getBoolean("clean",true);}
    boolean reconnect(){return store.getBoolean("reconnect",true);}
    boolean retryCsv(){return store.getBoolean("retryCsv",false);}
    String likes(){return store.getString("likes","");}
    String avoid(){return store.getString("avoid","");}

    static Set<String> tags(String s){
        Set<String> result=new LinkedHashSet<>();
        if(s!=null)for(String tag:s.toLowerCase(Locale.ROOT).split("[,;\\n]+")){
            String t=tag.trim().replaceAll("\\s+"," ");
            if(!t.isEmpty())result.add(t);
        }
        return result;
    }
    boolean accepts(Clip clip){
        if(clip==null)return false;
        int age=age(),lower=min(),upper=max();
        if(age>0 && clip.published<System.currentTimeMillis()-age*86400000L)return false;
        if(clip.duration<lower*60 || upper>0&&(clip.duration<=0||clip.duration>upper*60))return false;
        return avoid().isEmpty() || !clip.tags.isEmpty() && Collections.disjoint(tags(avoid()),tags(clip.tags));
    }
    double score(Clip clip){
        if(clip==null||likes().isEmpty())return 0;
        Set<String> liked=tags(likes());
        liked.retainAll(tags(clip.tags));
        return Math.min(3,liked.size()*1.5);
    }
}
