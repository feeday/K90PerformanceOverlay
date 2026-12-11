package com.ppt.k90monitor;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class StressTestActivity extends Activity {
    private static final float CPU_LIMIT=105f, BAT_LIMIT=45f;
    private static final int EXPORT=181;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private TextView status,result,details,chart,sensors,statistics;
    private Spinner duration,mode;
    private CheckBox root;
    private Button start,stop,probe,export;
    private volatile Session session;
    private volatile boolean destroyed;
    private String lastCsv="";
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final int[] seconds={30,60,180,300,900,1800,3600};

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(16),dp(16),dp(20));scroll.addView(box);
        addText(box,"CPU 压力测试 · 精确诊断",23);
        addText(box,"独立核心频率 / 驱动频率上限 / 温度源 / 实际计算吞吐量。仅只读检测，不改变系统调度或温控。",14);
        addText(box,"测试时长",16);
        duration=spinner(box,new String[]{"30 秒","1 分钟","3 分钟","5 分钟","15 分钟","30 分钟","1 小时"});duration.setSelection(2);
        addText(box,"负载模式（线程数，不绑定核心；由系统调度）",16);
        mode=spinner(box,new String[]{"全核 / 可用线程","单线程","双线程"});
        root=new CheckBox(this);root.setText("可选：使用 su 读取受限节点（仅只读，约数秒一次）");box.addView(root);
        addText(box,"保护：CPU 热点 ≥105°C（恢复旧版）/ 电池 ≥45°C / Android 热状态严重及以上停止。系统温控保持原状；高温停止不代表设备故障。",13);
        probe=button(box,"读取硬件、频率上限及传感器");probe.setOnClickListener(v->diagnose());
        start=button(box,"开始压力测试");start.setOnClickListener(v->begin());
        stop=button(box,"停止测试");stop.setEnabled(false);stop.setOnClickListener(v->{Session s=session;if(s!=null)end(s,"手动停止");});
        status=addText(box,"状态：未运行",15);
        result=addText(box,"测试结束后显示结果。",15);
        result.setTextColor(Color.rgb(25,40,58));
        result.setBackgroundColor(Color.rgb(232,241,252));
        result.setPadding(dp(12),dp(12),dp(12),dp(12));
        result.setTextIsSelectable(true);
        export=button(box,"导出 CSV（最近一次测试）");export.setEnabled(false);
        export.setOnClickListener(v->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/csv");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"cpu-test-"+System.currentTimeMillis()+".csv");startActivityForResult(i,EXPORT);});
        Button statsToggle=button(box,"展开详细采样统计");
        statistics=addText(box,"暂无测试数据",13);statistics.setTextIsSelectable(true);statistics.setVisibility(View.GONE);
        statsToggle.setOnClickListener(v->{boolean open=statistics.getVisibility()!=View.VISIBLE;statistics.setVisibility(open?View.VISIBLE:View.GONE);statsToggle.setText(open?"收起详细采样统计":"展开详细采样统计");});
        Button trendToggle=button(box,"展开频率与温度趋势");
        chart=addText(box,"最近 60 秒趋势：暂无",14);chart.setVisibility(View.GONE);
        trendToggle.setOnClickListener(v->{boolean open=chart.getVisibility()!=View.VISIBLE;chart.setVisibility(open?View.VISIBLE:View.GONE);trendToggle.setText(open?"收起频率与温度趋势":"展开频率与温度趋势");});
        Button dt=button(box,"展开 CPU 核心与频率上限");
        details=addText(box,"点击上方诊断或开始测试。",13);details.setTextIsSelectable(true);details.setVisibility(View.GONE);
        dt.setOnClickListener(v->{boolean open=details.getVisibility()!=View.VISIBLE;details.setVisibility(open?View.VISIBLE:View.GONE);dt.setText(open?"收起 CPU 核心与频率上限":"展开 CPU 核心与频率上限");});
        Button st=button(box,"展开全部传感器原始数据");
        sensors=addText(box,"暂无采样",13);sensors.setTextIsSelectable(true);sensors.setVisibility(View.GONE);
        st.setOnClickListener(v->{boolean open=sensors.getVisibility()!=View.VISIBLE;sensors.setVisibility(open?View.VISIBLE:View.GONE);st.setText(open?"收起全部传感器":"展开全部传感器原始数据");});
        setContentView(scroll);
    }
    private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private TextView addText(LinearLayout box,String s,int size){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(dp(3),dp(8),dp(3),dp(8));box.addView(t);return t;
    }
    private Button button(LinearLayout box,String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);box.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private Spinner spinner(LinearLayout box,String[] options){
        Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,options);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);box.addView(s,new LinearLayout.LayoutParams(-1,dp(48)));return s;
    }
    private int thermalStatus(){
        if(Build.VERSION.SDK_INT<29)return -1;
        try{PowerManager p=(PowerManager)getSystemService(POWER_SERVICE);return p==null?-1:p.getCurrentThermalStatus();}catch(Exception e){return -1;}
    }
    private String thermalLabel(int t){
        String[] names={"无","轻度","中度","严重","危急","紧急","关机"};
        return t>=0&&t<names.length?names[t]+"("+t+")":"不可读";
    }
    private void controls(boolean running){
        start.setEnabled(!running);stop.setEnabled(running);probe.setEnabled(!running);
        duration.setEnabled(!running);mode.setEnabled(!running);root.setEnabled(!running);
        export.setEnabled(!running&&!lastCsv.isEmpty());
    }
    private void diagnose(){
        probe.setEnabled(false);start.setEnabled(false);root.setEnabled(false);
        boolean useRoot=root.isChecked();status.setText("正在读取诊断节点（无压力负载）");
        io.execute(()->{
            CpuDiagnostics.RootData rd=useRoot?CpuDiagnostics.readRoot():null;
            CpuDiagnostics.Reading r=new CpuDiagnostics().sample(true,rd);
            MetricReader m=new MetricReader(this);float bat=m.readBatteryTemp();
            String text=describe(r,rd,bat,thermalStatus());
            ui.post(()->{if(destroyed)return;details.setText("只读诊断快照（非实时）\n"+text);sensors.setText(describeSensors(r));status.setText("只读诊断完成");controls(false);});
        });
    }
    private void begin(){
        if(session!=null)return;
        int avail=Math.max(1,Runtime.getRuntime().availableProcessors());
        int n=mode.getSelectedItemPosition()==1?1:mode.getSelectedItemPosition()==2?Math.min(2,avail):avail;
        Session s=new Session(n,seconds[duration.getSelectedItemPosition()],root.isChecked());
        session=s;controls(true);result.setText("测试进行中");statistics.setText("本次统计将在测试结束后生成");chart.setText("趋势：采样中");
        status.setText("检查温度保护与可用核心…");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Independent loops: root subprocess cannot block the temperature/fast sampler.
        if(s.useRoot)s.rootExecutor.scheduleWithFixedDelay(()->{
            if(!s.active.get()||s.rootDenied)return;
            if(s.rootData!=null&&!s.rootNeeded)return;
            CpuDiagnostics.RootData d=CpuDiagnostics.readRoot();
            s.rootData=d;
            if(!d.state.startsWith("su UID 0"))s.rootDenied=true;
        },0,2500,TimeUnit.MILLISECONDS);
        s.slow.scheduleWithFixedDelay(()->{
            try{slowTick(s);}catch(Exception e){end(s,"诊断异常："+e.getClass().getSimpleName());}
        },0,1000,TimeUnit.MILLISECONDS);
        s.fast.scheduleWithFixedDelay(()->{
            try{fastTick(s);}catch(Exception e){end(s,"频率采样异常："+e.getClass().getSimpleName());}
        },100,100,TimeUnit.MILLISECONDS);
    }
    private void startWorkers(Session s){
        if(!s.active.get())return;
        s.started=SystemClock.elapsedRealtime();
        s.startedWork=true;
        for(int i=0;i<s.threads;i++){
            final int id=i;
            if(!s.active.get())break;
            try{s.workers.submit(()->work(s,id));}catch(RejectedExecutionException ignored){}
        }
    }
    private static void work(Session s,int id){
        long x=0x9E3779B97F4A7C15L^(id*0xBF58476D1CE4E5B9L);
        double d=1.000001+id*0.00001;
        while(s.active.get()&&!Thread.currentThread().isInterrupted()){
            int count=0;
            for(int i=0;i<2048;i++){
                if((i&127)==0&&!s.active.get())break;
                x^=x<<13;x^=x>>>7;x^=x<<17;
                d=Math.sqrt(Math.abs(d*1.000000119+(x&0xFFFF)+1.0));
                d+=Math.sin(d+(x&255)*0.001);
                if(d>1000000.0)d*=0.000001;
                count++;
            }
            s.sinks.set(id,x^Double.doubleToRawLongBits(d));
            s.ops.addAndGet(id,count);
        }
    }
    private void fastTick(Session s){
        if(!s.active.get())return;
        if(!s.startedWork)return;
        if(SystemClock.elapsedRealtime()-s.started>=s.seconds*1000L){end(s,"测试完成");return;}
        CpuDiagnostics.Reading r=s.diagnostics.sample(false,null);
        synchronized(s){if(s.active.get())s.fastStats.add(r);}
    }
    private void slowTick(Session s){
        if(!s.active.get())return;
        CpuDiagnostics.RootData rd=s.rootData;
        CpuDiagnostics.Reading r=s.diagnostics.sample(true,rd);
        float bat=s.metrics.readBatteryTemp();
        int thermal=thermalStatus();
        CpuDiagnostics.Zone hot=r.hottestCpu();
        float cpu=hot==null?Float.NaN:hot.temp;
        s.rootNeeded=r.cores.isEmpty()||hot==null;
        for(CpuDiagnostics.Core c:r.cores)if((!"0".equals(c.online)&&c.cur<=0)||c.hw<=0||c.max<=0||c.access.startsWith("ROOT"))s.rootNeeded=true;
        if(hot!=null&&hot.access.startsWith("ROOT"))s.rootNeeded=true;
        String unsafe=null;
        if(Float.isFinite(cpu)&&cpu>=CPU_LIMIT)unsafe="CPU 热点保护："+hot.type+" "+temp(cpu);
        else if(Float.isFinite(bat)&&bat>=BAT_LIMIT)unsafe="电池温度保护："+temp(bat);
        else if(thermal>=3)unsafe="Android 热保护："+thermalLabel(thermal);
        else if(!Float.isFinite(cpu)&&!Float.isFinite(bat))unsafe="CPU 与电池温度均不可读，安全停止";
        else if(!Float.isFinite(cpu)&&thermal<0)unsafe="CPU 温度与系统热状态均不可读，安全停止";
        long now=SystemClock.elapsedRealtime();
        long operations=s.totalOps();
        float usage=s.metrics.readCpuUsageForTest();
        double rate=0;
        synchronized(s){
            if(!s.active.get())return;
            if(s.startedWork){
                long elapsed=Math.max(0,now-s.started);
                if(s.lastRateAt>0&&now>s.lastRateAt)rate=(operations-s.lastOps)*1000.0/(now-s.lastRateAt);
                s.slowStats.add(r);s.usage.add(usage);s.cpu.add(cpu);s.bat.add(bat);
                if(hot!=null&&(!Float.isFinite(s.hotTemp)||cpu>s.hotTemp)){s.hotTemp=cpu;s.hotName=hot.type+" ("+hot.path+", "+hot.access+")";}
                s.log(elapsed,r,rd,cpu,hot,bat,thermal,usage,operations,rate);
                s.push(r.peak(),r.mean(),cpu,rate);
            }
            s.lastRateAt=now;s.lastOps=operations;
            s.lastReading=r;s.lastBat=bat;s.lastThermal=thermal;
        }
        if(unsafe!=null){end(s,unsafe);return;}
        if(!s.startedWork){
            startWorkers(s);
            s.lastRateAt=s.started;s.lastOps=0;
        }
        if(!s.active.get())return;
        String state="运行 "+Math.max(0,(now-s.started)/1000)+" / "+s.seconds+" 秒 · "+s.threads+" 线程\n"
                +"可读核心 "+r.readable()+"/"+r.cores.size()+"（已发现） | Android 热状态 "+thermalLabel(thermal)+"\n"
                +"当前峰值 "+freq(r.peak())+" | 完整在线核心均值 "+freq(r.mean())+"\n"
                +"CPU "+temp(cpu)+" | BAT "+temp(bat)+" | 占用 "+percent(usage)+"\n"
                +"吞吐 "+rate(rate)+" 次迭代/秒"
                +(hot==null?"\n警告：CPU 传感器不可读；依赖电池和系统热状态。":"");
        String detail=describe(r,rd,bat,thermal),trend;
        synchronized(s){trend=s.trend();}
        ui.post(()->{if(!destroyed&&session==s&&s.active.get()){status.setText(state);details.setText("测试中采样\n"+detail);sensors.setText(describeSensors(r));chart.setText(trend);}});
    }
    private void end(Session s,String reason){
        if(!s.active.compareAndSet(true,false))return;
        s.workers.shutdownNow();s.fast.shutdownNow();s.slow.shutdownNow();s.rootExecutor.shutdownNow();
        long elapsed=s.startedWork?Math.max(0,SystemClock.elapsedRealtime()-s.started):0;
        // Stop immediately; collect final counters once workers have left their bounded loop.
        Thread finisher=new Thread(()->{
            try{s.workers.awaitTermination(300,TimeUnit.MILLISECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            String summary,detail,trend,csv,stats;
            synchronized(s){
                summary=s.summary(reason,elapsed);stats=s.detailedStats(elapsed);csv=s.csv.toString();trend=s.trend();
                detail=s.lastReading==null?"未获得诊断样本":describe(s.lastReading,s.rootData,s.lastBat,s.lastThermal);
            }
            ui.post(()->{
                if(destroyed||session!=s)return;
                session=null;lastCsv=csv;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                status.setText("已停止："+reason);result.setText(summary);statistics.setText(stats);details.setText("结束前最后快照（非实时）\n"+detail);sensors.setText(s.lastReading==null?"暂无":describeSensors(s.lastReading));chart.setText(trend);controls(false);
            });
        },"cpu-finish");finisher.setDaemon(true);finisher.start();
    }
    @Override protected void onPause(){Session s=session;if(s!=null)end(s,"页面离开，测试停止");super.onPause();}
    @Override protected void onDestroy(){destroyed=true;Session s=session;if(s!=null)end(s,"页面关闭");ui.removeCallbacksAndMessages(null);io.shutdownNow();super.onDestroy();}
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);
        if(req!=EXPORT||code!=RESULT_OK||data==null||data.getData()==null)return;
        final android.net.Uri uri=data.getData();final String csv=lastCsv;
        io.execute(()->{
            String message;
            try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                if(out==null)throw new IOException("无法打开输出文件");
                out.write(csv.getBytes(StandardCharsets.UTF_8));message="CSV 已导出";
            }catch(Exception e){message="导出失败："+e.getMessage();}
            final String m=message;ui.post(()->{if(!destroyed)Toast.makeText(this,m,Toast.LENGTH_LONG).show();});
        });
    }
    private static String freq(long khz){return khz>0?String.format(Locale.US,"%.3f GHz",khz/1000000.0):"不可读";}
    private static String temp(float v){return Float.isFinite(v)?String.format(Locale.US,"%.1f°C",v):"不可读";}
    private static String percent(float v){return Float.isFinite(v)?String.format(Locale.US,"%.1f%%",v):"不可读";}
    private static String rate(double n){return String.format(Locale.US,"%,.0f",n);}
    private String describe(CpuDiagnostics.Reading r,CpuDiagnostics.RootData rd,float bat,int thermal){
        StringBuilder b=new StringBuilder();
        b.append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append(" / ").append(Build.DEVICE);
        if(Build.VERSION.SDK_INT>=31)b.append(" / ").append(Build.SOC_MODEL);
        b.append("\n应用 UID ").append(android.os.Process.myUid()).append(" | ").append(rd==null?r.rootState:rd.state)
         .append("\n可用线程 ").append(Runtime.getRuntime().availableProcessors()).append(" | 已发现核心 ").append(r.cores.size()).append(" | 当前可读 ").append(r.readable())
         .append("\nCPUFreq：当前 / 驱动硬件上限 / 系统上限 / 系统下限\n");
        for(CpuDiagnostics.Core c:r.cores){
            b.append("CPU").append(c.id).append(" [").append("0".equals(c.online)?"离线":"1".equals(c.online)?"在线":"状态未知").append("] ").append(c.policy).append("\n")
             .append(freq(c.cur)).append(" / ").append(freq(c.hw)).append(" / ").append(freq(c.max)).append(" / ").append(freq(c.min));
            if(c.hw>0&&c.max>0&&c.max<c.hw)b.append(" · 上限受限");
            b.append("\n").append(c.source).append(" ").append(c.access).append(" ").append(c.governor).append("\n");
        }
        CpuDiagnostics.Zone hot=r.hottestCpu();
        b.append("\nCPU 热点来源：").append(hot==null?"不可读":hot.type+" "+hot.path+" "+temp(hot.temp)+" raw="+hot.raw)
         .append("\n电池：").append(temp(bat)).append(" / Android：").append(thermalLabel(thermal));
        b.append("\nscaling_cur_freq 可能为驱动请求频率，并非硬件时钟实测；policy 共享值不代表独立硬件计数。不可读不等于锁频。");
        return b.toString();
    }
    private String describeSensors(CpuDiagnostics.Reading r){
        StringBuilder b=new StringBuilder("thermal_zone 原始快照（已知非温度节点不换算；其他温度候选按 m°C）\n");
        for(CpuDiagnostics.Zone z:r.zones)b.append(z.path.substring(z.path.lastIndexOf('/')+1)).append(" ").append(z.type).append(" = ")
          .append(CpuDiagnostics.nonTemperatureZone(z.type)?"非温度/原始值":temp(z.temp))
          .append(" [raw=").append(z.raw).append(", ").append(z.access).append("]\n");
        return b.toString();
    }
    private static String csv(String v){return "\""+v.replace("\"","\"\"").replace("\n"," ").replace("\r"," ")+"\"";}
    private static String val(long n){return n>0?Long.toString(n):"";}
    private static String val(float n){return Float.isFinite(n)?Float.toString(n):"";}
    private static final class Value{
        long count;double sum;float max=Float.NaN;
        void add(float v){if(Float.isFinite(v)){count++;sum+=v;if(!Float.isFinite(max)||v>max)max=v;}}
        float avg(){return count==0?Float.NaN:(float)(sum/count);}
    }
    private static final class Stat {
        long samples,complete,meanSum,peak=-1,min=Long.MAX_VALUE;
        final Map<Integer,CoreStat> perCore=new TreeMap<>();
        void add(CpuDiagnostics.Reading r){
            samples++;
            long mean=r.mean();if(mean>0){meanSum+=mean;complete++;}
            for(CpuDiagnostics.Core c:r.cores){
                CoreStat st=perCore.get(c.id);if(st==null){st=new CoreStat();perCore.put(c.id,st);}
                st.seen++;
                if(c.cur>0){st.read++;st.sum+=c.cur;st.peak=Math.max(st.peak,c.cur);peak=Math.max(peak,c.cur);min=Math.min(min,c.cur);}
            }
        }
        String line(){return "峰值 "+freq(peak)+" / 最低 "+freq(min==Long.MAX_VALUE?-1:min)+" / 完整在线核心样本均值 "+freq(complete==0?-1:meanSum/complete)+"\n完整样本 "+complete+"/"+samples;}
    }
    private static final class CoreStat{long seen,read,sum,peak=-1;}
    private final class Session {
        final int threads,seconds;final boolean useRoot;
        final AtomicBoolean active=new AtomicBoolean(true);
        final AtomicLongArray ops,sinks;
        final ExecutorService workers;
        final ScheduledExecutorService fast=Executors.newSingleThreadScheduledExecutor(),slow=Executors.newSingleThreadScheduledExecutor(),rootExecutor=Executors.newSingleThreadScheduledExecutor();
        final CpuDiagnostics diagnostics=new CpuDiagnostics();final MetricReader metrics=new MetricReader(StressTestActivity.this);
        final Stat fastStats=new Stat(),slowStats=new Stat();final Value usage=new Value(),cpu=new Value(),bat=new Value();
        final StringBuilder csv=new StringBuilder("device,mode_threads,elapsed_ms,core,online,policy,current_khz,source,access,hardware_max_khz,system_max_khz,system_min_khz,governor,cpu_hot_c,cpu_sensor,cpu_sensor_raw,battery_c,android_thermal_status,cpu_usage_percent,iterations_total,iterations_per_second,root_state\n");
        final ArrayDeque<double[]> series=new ArrayDeque<>();
        volatile CpuDiagnostics.RootData rootData;
        volatile boolean rootDenied,rootNeeded=true,startedWork;
        volatile long started;
        long lastRateAt,lastOps;float hotTemp=Float.NaN,lastBat=Float.NaN;int lastThermal=-1;String hotName="";
        CpuDiagnostics.Reading lastReading;
        Session(int threads,int seconds,boolean root){this.threads=threads;this.seconds=seconds;useRoot=root;ops=new AtomicLongArray(threads);sinks=new AtomicLongArray(threads);workers=Executors.newFixedThreadPool(threads);}
        long totalOps(){long n=0;for(int i=0;i<threads;i++)n+=ops.get(i);return n;}
        void log(long elapsed,CpuDiagnostics.Reading r,CpuDiagnostics.RootData rd,float cpu,CpuDiagnostics.Zone hot,float bat,int thermal,float usage,long ops,double rate){
            List<CpuDiagnostics.Core> cores=r.cores.isEmpty()?Collections.singletonList(new CpuDiagnostics.Core(-1)):r.cores;
            for(CpuDiagnostics.Core c:cores){
                csv.append(StressTestActivity.csv(Build.MODEL)).append(',').append(threads).append(',').append(elapsed).append(',').append(c.id).append(',')
                .append(StressTestActivity.csv(c.online)).append(',').append(StressTestActivity.csv(c.policy)).append(',').append(val(c.cur)).append(',')
                .append(StressTestActivity.csv(c.source)).append(',').append(StressTestActivity.csv(c.access)).append(',').append(val(c.hw)).append(',').append(val(c.max)).append(',').append(val(c.min)).append(',')
                .append(StressTestActivity.csv(c.governor)).append(',').append(val(cpu)).append(',').append(StressTestActivity.csv(hot==null?"":hot.type+" "+hot.path)).append(',')
                .append(StressTestActivity.csv(hot==null?"":hot.raw)).append(',').append(val(bat)).append(',').append(thermal<0?"":thermal).append(',').append(val(usage)).append(',').append(ops).append(',')
                .append(String.format(Locale.US,"%.1f",rate)).append(',').append(StressTestActivity.csv(rd==null?"未请求/等待":rd.state)).append('\n');
            }
        }
        void push(long peak,long mean,float cpu,double rate){if(series.size()>=60)series.removeFirst();series.addLast(new double[]{peak>0?peak/1000000.0:Double.NaN,mean>0?mean/1000000.0:Double.NaN,cpu,rate});}
        String trend(){
            return "最近 "+series.size()+" 个慢采样点（左旧右新；·为缺失）\n峰值 0–6 GHz\n"+spark(0,0,6)+"\n均值 0–6 GHz\n"+spark(1,0,6)+"\nCPU 0–100°C\n"+spark(2,0,100);
        }
        String spark(int idx,double lo,double hi){
            String bars="▁▂▃▄▅▆▇█";StringBuilder b=new StringBuilder();
            for(double[] row:series){double v=row[idx];b.append(Double.isFinite(v)?bars.charAt((int)Math.max(0,Math.min(7,Math.floor((v-lo)/(hi-lo)*8)))):'·');}return b.toString();
        }
        String summary(String reason,long elapsed){
            long total=totalOps();
            Stat main=fastStats.samples>0?fastStats:slowStats;
            return "测试结果 · "+reason
                +"\n实际时长："+String.format(Locale.US,"%.2f",elapsed/1000.0)+" 秒 / "+seconds+" 秒"
                +"\n负载线程："+threads+"（未绑定）"
                +"\n\nCPU 频率（"+(main==fastStats?"APP 快采样":"慢采样") +"）"
                +"\n平均："+freq(main.complete==0?-1:main.meanSum/main.complete)
                +"\n最高："+freq(main.peak)
                +"\n最低："+freq(main.min==Long.MAX_VALUE?-1:main.min)
                +"\n完整样本："+main.complete+"/"+main.samples
                +"\n\nCPU 平均占用："+percent(usage.avg())
                +"\nCPU 最高温度："+temp(cpu.max)
                +"\n电池最高温度："+temp(bat.max)
                +"\n\n平均吞吐："+(elapsed>0?rate(total*1000.0/elapsed):"不可读")+" 次/秒"
                +"\n总迭代："+rate(total);
        }
        String detailedStats(long elapsed){
            StringBuilder b=new StringBuilder("APP 快采样（目标 100ms）\n").append(fastStats.line())
            .append("\n\nAPP/可选 Root 慢采样（目标 1s）\n").append(slowStats.line())
            .append("\n\nCPU 热点来源：").append(hotName.isEmpty()?"不可读":hotName)
            .append("\n每核心 APP 快采样：平均 / 峰值 / 可读样本");
            for(Map.Entry<Integer,CoreStat> e:fastStats.perCore.entrySet()){
                CoreStat c=e.getValue();b.append("\nCPU").append(e.getKey()).append(" ").append(freq(c.read>0?c.sum/c.read:-1)).append(" / ").append(freq(c.peak)).append(" / ").append(c.read).append("/").append(c.seen);
            }
            b.append("\n\n每核心慢采样：平均 / 峰值 / 可读样本");
            for(Map.Entry<Integer,CoreStat> e:slowStats.perCore.entrySet()){
                CoreStat c=e.getValue();b.append("\nCPU").append(e.getKey()).append(" ").append(freq(c.read>0?c.sum/c.read:-1)).append(" / ").append(freq(c.peak)).append(" / ").append(c.read).append("/").append(c.seen);
            }
            b.append("\n实际快采样率约 ").append(elapsed>0?String.format(Locale.US,"%.1f Hz",fastStats.samples*1000.0/elapsed):"不可读")
            .append("\n均值只统计完整在线核心样本；快/慢采样分别报告。吞吐为本程序固定循环迭代数，不是通用跑分。");
            return b.toString();
        }
    }
}
