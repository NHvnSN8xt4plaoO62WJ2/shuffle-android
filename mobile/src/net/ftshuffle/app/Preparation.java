package net.ftshuffle.app;

import java.util.Locale;

final class Preparation {
    enum Decision { WAIT, GATE, SHOW, SKIP, CONNECT, RETRY }
    private long started, firstError=-1, playable=-1, emptySince=-1;
    private boolean connected, prepared, offline, broken, service, binding, revealed, negotiating;
    private int frames;

    Preparation(long now){ started=now; }
    void retryScript(long now){
        started=now;
        binding=negotiating=true;
        prepared=false;
        firstError=-1;
    }
    void unavailable(){service=true;}
    void reject(){broken=true;}
    boolean verified(){return prepared;}
    boolean offline(){return offline;}
    boolean rejected(){return broken;}
    boolean bound(){return connected||binding||prepared;}

    static boolean stopFailed(String message){
        int index=message.lastIndexOf(" resp_body=");
        if(index<0)return true;
        String response=message.substring(index+11).replace(" ","");
        return response.contains("\"success\":false") || response.contains("\"connected\":false") ||
                response.contains("\"error\":") && !response.contains("\"error\":null") && !response.contains("\"error\":false");
    }

    void message(String line,long now) {
        if(line==null)return;
        if(line.startsWith("[handy]")){
            int result=line.lastIndexOf(" resp_body=");
            if(result<0)return;
            String response=line.substring(result+11);
            if(line.contains(" url=/connected ")){
                binding=true;
                if(response.contains("\"connected\":true")){connected=true;offline=false;}
                if(response.contains("\"connected\":false")){connected=false;prepared=false;offline=true;}
            } else if(line.contains(" url=/hssp/play ") && response.contains("\"error\"")){
                String lower=response.toLowerCase(Locale.ROOT);
                if(lower.contains("offline") || lower.contains("disconnected") || lower.contains("not connected")){
                    offline=true;prepared=false;
                }
            } else if(line.contains(" url=/hssp/setup ")){
                binding=true;
                negotiating=false;
                if(response.contains("\"error\"")) problem(response,now);
                else if(response.contains("\"play_state\":") || response.contains("\"points\":")
                        || response.contains("\"success\":true")){
                    connected=true;offline=false;prepared=true;firstError=-1;
                }
            }
        } else if(line.startsWith("[Player] Handy:") && line.toLowerCase(Locale.ROOT).matches(".*(disconnected|not connected|device offline).*")){
            offline=true;prepared=false;
        } else if(line.startsWith("[Player] Handy: failed to prepare script")){
            // FapTap tries preparation before it finishes checking the firmware.
            if(line.contains("Compatibility not checked yet") || line.contains("Using native API v3 control path")){
                if(!prepared){binding=true;negotiating=true;firstError=-1;}
            } else {
                negotiating=false;
                problem(line,now);
            }
        } else if(line.startsWith("[Player] Failed to load script actions")){
            if(line.contains("Failed to fetch script"))broken=true;
            else if(firstError<0)firstError=now;
        }
    }

    private void problem(String reason,long now){
        String s=reason.toLowerCase(Locale.ROOT);
        if(s.contains("not connected") || s.contains("offline") || s.contains("disconnected")
                || s.contains("\"connected\":false") || s.contains("connection key")){
            offline=true; prepared=false;
        } else if(s.contains("unauthorized") || s.contains("too many requests") ||
                s.contains("429") || s.contains("401") || s.contains("403") ||
                s.contains("network error") || s.contains("failed to fetch")){
            service=true;
        } else if(s.contains("request failed (400)") || s.contains("http_400")
                || s.contains("invalid script") || s.contains("failed to download"))broken=true;
        else if(firstError<0)firstError=now;
    }

    Decision decide(String status,boolean saved,long now){
        if(!"empty".equals(status) || !prepared)emptySince=-1;
        if("gate".equals(status)){
            started=now;
            return Decision.GATE;
        }
        if(service)return Decision.RETRY;
        if(offline)return Decision.CONNECT;
        if(broken)return Decision.SKIP;
        if(prepared && "empty".equals(status)){
            if(emptySince<0)emptySince=now;
            if(now-emptySince>=5000)return Decision.SKIP;
        }
        if("source".equals(status) || ("failed".equals(status) && !negotiating)){
            if(firstError<0)firstError=now;
        } else if(prepared && "media".equals(status)) firstError=-1;
        if(firstError>=0 && now-firstError>=1800)return Decision.SKIP;
        if("media".equals(status) && prepared && firstError<0){
            if(playable<0)playable=now;
            if(++frames>=2 && now-playable>=250)revealed=true;
            if(revealed)return Decision.SHOW;
        } else {
            playable=-1;frames=0;
        }
        if(revealed && !"source".equals(status) && !"failed".equals(status) && prepared)
            return Decision.SHOW;
        long age=now-started;
        if(!bound() && !saved && age>=4500)return Decision.CONNECT;
        if(age>=26000){
            if(!bound())return Decision.CONNECT;
            if(!prepared && (negotiating || "media".equals(status)))return Decision.RETRY;
            return Decision.SKIP;
        }
        return Decision.WAIT;
    }
}
