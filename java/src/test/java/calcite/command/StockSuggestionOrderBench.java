package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Optional scoped collector A/B, no timing assertions or server-TPS claim.
 * Source-compatible with the prior accumulator for same-input comparisons. */
public final class StockSuggestionOrderBench {
    public static void main(String[] args)throws Exception{
        int warm=args.length>0?Integer.parseInt(args[0]):150,rounds=args.length>1?Integer.parseInt(args[1]):100;
        var names=new ArrayList<String>();for(int i=0;i<3000;i++){
            int n=(i*7919)%2000;names.add(i%3==0?"Pack:Shop/"+n:"pack:shop/"+n);
        }
        var request=new PlayCommandSuggestions.Request(82,"tag @s remove ");
        long guard=0;for(int i=0;i<warm;i++){var r=StockSuggestionOrder.response(request,14,names);guard+=r.suggestions().getLast().hashCode();}
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported())throw new IllegalStateException("thread allocation measurement unavailable");
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId();var times=new long[rounds];var allocation=new long[rounds];
        PlayCommandSuggestions.Response last=null;
        for(int i=0;i<rounds;i++){
            long bytes=bean.getThreadAllocatedBytes(thread),t=System.nanoTime();
            last=StockSuggestionOrder.response(request,14,names);
            times[i]=System.nanoTime()-t;allocation[i]=bean.getThreadAllocatedBytes(thread)-bytes;
            guard+=last.suggestions().getLast().hashCode();
        }
        Arrays.sort(times);Arrays.sort(allocation);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(last.encode()));
        System.out.printf(Locale.ROOT,"warmup=%d rounds=%d p50=%.3fms p95=%.3fms allocation_p50=%dB wire=%s guard=%d%n",
                warm,rounds,times[rounds/2]/1e6,times[(int)Math.ceil(rounds*.95)-1]/1e6,allocation[rounds/2],hash,guard);
    }
}
