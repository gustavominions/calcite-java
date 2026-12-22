package calcite.wire;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.function.Consumer;

/** Pre-join accounting; all calls run under the listener's connection lock. */
final class PendingConnectionLimit {
    static final int DEFAULT = 32;
    static final long EXEMPT = -1;
    private static final long QUIET = 60_000_000_000L;
    private final int limit;
    private final boolean logIps;
    private final Consumer<String> warning;
    private final HashMap<Long,Integer> pending = new HashMap<>();
    private final HashMap<Long,Long> named = new HashMap<>();

    PendingConnectionLimit(int limit, boolean logIps, Consumer<String> warning) {
        this.limit = Math.max(0,limit);
        this.logIps = logIps;
        this.warning = warning;
    }

    long key(InetAddress ip) {
        if (limit == 0 || ip == null) return EXEMPT;
        byte[] b = ip.getAddress();
        int offset = 0;
        if (b.length == 16) {
            int zeros = 0;
            while (zeros < 15 && b[zeros] == 0) zeros++;
            if (zeros == 10 && b[10] == -1 && b[11] == -1) offset = 12;
            else {
                int a = b[0] & 255, c = b[1] & 255;
                if ((zeros == 15 && b[15] == 1) || (a & 254) == 252 || (a == 254 && (c & 192) == 128)) return EXEMPT;
                long key = 1;
                for(int i=0;i<6;i++) key = (key << 8) | (b[i]&255);
                return key;
            }
        }
        int a = b[offset] & 255, c = b[offset+1] & 255;
        if (a==127 || a==10 || (a==172 && (c&240)==16) || (a==192 && c==168) ||
                (a==169 && c==254) || (a==100 && (c&192)==64)) return EXEMPT;
        return ((long)a<<24) | ((long)c<<16) | ((long)(b[offset+2]&255)<<8) | (b[offset+3]&255);
    }

    boolean acquire(long key, InetAddress ip, long now) {
        if (key == EXEMPT) return true;
        int count = pending.getOrDefault(key,0);
        if (count >= limit) {
            named.values().removeIf(t -> now - t >= QUIET);
            if (named.size() < 256 && named.putIfAbsent(key,now) == null)
                warning.accept("Turned away a connection from " + (logIps ? display(ip) : "IP hidden")
                        + ": it already has " + limit + " whose players haven't joined. pending-connections-per-address in calcite.properties sets the limit");
            return false;
        }
        pending.put(key,count+1);
        return true;
    }

    private static String display(InetAddress ip) {
        byte[] b=ip.getAddress();
        if(b.length!=16)return ip.getHostAddress();
        int[] group=new int[8];
        int start=-1,longest=1;
        for(int i=0;i<8;i++)group[i]=((b[2*i]&255)<<8)|(b[2*i+1]&255);
        for(int i=0;i<8;){
            if(group[i]!=0){i++;continue;}
            int j=i+1;
            while(j<8&&group[j]==0)j++;
            if(j-i>longest){longest=j-i;start=i;}
            i=j;
        }
        var text=new StringBuilder();
        for(int i=0;i<8;){
            if(i==start){text.append("::");i+=longest;continue;}
            if(!text.isEmpty()&&text.charAt(text.length()-1)!=':')text.append(':');
            text.append(Integer.toHexString(group[i++]));
        }
        if(ip instanceof java.net.Inet6Address v6&&v6.getScopeId()!=0)text.append('%').append(v6.getScopeId());
        return text.toString();
    }

    void release(long key) {
        if (key == EXEMPT) return;
        int count = pending.get(key);
        if (count == 1) pending.remove(key);
        else pending.put(key,count-1);
    }
}
