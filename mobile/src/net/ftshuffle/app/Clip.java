package net.ftshuffle.app;

final class Clip {
    final String id,creator,scriptId,title,tags;
    final int duration;
    final long published;
    Clip(String id,String creator,String scriptId,String title,String tags,int duration,long published){
        this.id=id;this.creator=creator==null?"":creator;
        this.scriptId=scriptId==null?"":scriptId;this.title=title==null?"":title;
        this.tags=tags==null?"":tags;this.duration=duration;this.published=published;
    }
}
