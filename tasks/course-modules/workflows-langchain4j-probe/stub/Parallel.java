import dev.langchain4j.agentic.*; import dev.langchain4j.agentic.scope.*; import dev.langchain4j.agentic.agent.*; import dev.langchain4j.service.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.model.ollama.*; import dev.langchain4j.agentic.patterns.voting.*;
import java.util.*; import java.time.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class Parallel {
  public record Section(String id,String text){}
  public record Findings(List<String> clauses){}  public record Gap(String why){}
  public interface Reviewer { @UserMessage("Review {{section}} of {{preamble}}") @Agent(outputKey="findings") Findings review(@V("section") Section section, @V("preamble") String preamble); }
  public interface Reviews { @Agent List<Object> all(@V("sections") List<Section> sections, @V("preamble") String preamble); }
  static final List<Section> FIVE=List.of("a","b","c","d","e").stream().map(x->new Section("sec-"+x,"text")).toList();
  static OllamaChatModel m(Stub s,Duration t){ return OllamaChatModel.builder().baseUrl(s.url()).modelName("m").temperature(0.0).think(false).numPredict(100).timeout(t).maxRetries(0).supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA)).build(); }
  static Reviews reviews(ChatModel model, Executor ex, boolean handler){ var b=AgenticServices.parallelMapperBuilder(Reviews.class).subAgents(AgenticServices.agentBuilder(Reviewer.class).chatModel(model).build()).itemsProvider("sections"); if(ex!=null) b.executor(ex); if(handler) b.errorHandler(c->{ Throwable t=c.exception(); while(t.getCause()!=null) t=t.getCause(); return ErrorRecoveryResult.result(new Gap(c.agentName()+": "+t.getClass().getSimpleName()+" "+t.getMessage())); }); return b.build(); }
  static void ex(String t,Throwable e){ StringBuilder b=new StringBuilder(t); for(Throwable c=e;c!=null;c=c.getCause()) if(c.getMessage()!=null) b.append("\n     <- ").append(c.getClass().getSimpleName()).append(": ").append(c.getMessage().replace("\n","\\n")); System.out.println("  "+b); }
  interface Do{ Object go() throws Exception; }
  static void run(String n,Stub s,Do d){ long t=System.nanoTime(); Object r; try{ r=d.go(); System.out.println("  "+n+" -> "+r); }catch(Exception e){ ex(n,e);} System.out.println("     calls="+s.got.size()+" max at once="+s.max.get()+" ms="+(System.nanoTime()-t)/1000000+" still open="+s.now.get()); s.got.clear(); s.max.set(0); }
  public interface A1 { @UserMessage("x {{x}}") @Agent(outputKey="o") String a(@V("x") String x); }
  public interface A2 { @UserMessage("critic {{o}}") @Agent(outputKey="score") String b(@V("o") String o); }
  public interface One { @Agent String go(@V("x") String x); }
  public static void main(String[] a) throws Exception {
    java.util.function.Function<String,Stub.R> f=b->b.contains("sec-b")?new Stub.R(500,"{\"error\":\"prompt text\"}",0):b.contains("sec-d")?Stub.ok("x","stop",6000):Stub.ok("{\"clauses\":[\"1.2\"]}","stop",200);
    try(Stub s=new Stub(f)){ System.out.println("== parallel mapper, one 500, one hang (timeout 1.5 s)");
      run("no handler, default executor",s,()->reviews(m(s,Duration.ofMillis(1500)),null,false).all(FIVE,"p"));
      run("handler, default executor",s,()->reviews(m(s,Duration.ofMillis(1500)),null,true).all(FIVE,"p"));
      Metered me=new Metered(m(s,Duration.ofMillis(1500)),1,15); ExecutorService three=Executors.newFixedThreadPool(3);
      run("handler, 3 threads, metered",s,()->reviews(me,three,true).all(FIVE,"p")); me.trace.forEach(t->System.out.println("       "+t));
      Metered poor=new Metered(m(s,Duration.ofMillis(1500)),0.00016,15); run("budget for two",s,()->reviews(poor,three,true).all(FIVE,"p")); poor.trace.forEach(t->System.out.println("       "+t)); System.out.println("       spent "+poor.spent+" worst "+(poor.inFlight));
      Metered capped=new Metered(m(s,Duration.ofMillis(1500)),1,3); run("step cap 3",s,()->reviews(capped,three,true).all(FIVE,"p"));
      three.shutdown();
      ExecutorService doomed=Executors.newFixedThreadPool(2); Thread main=Thread.currentThread();
      Thread.ofVirtual().start(()->{ try{ Thread.sleep(300);}catch(Exception e){} doomed.shutdownNow(); }); Thread w=Thread.ofPlatform().daemon().start(()->run("executor shut down at a deadline (300 ms)",s,()->reviews(m(s,Duration.ofMillis(5000)),doomed,true).all(FIVE,"p"))); w.join(8000); System.out.println("     returned within 8 s: "+!w.isAlive());
      s.got.clear();
      ExecutorService ex2=Executors.newCachedThreadPool(r->{Thread t=new Thread(r);t.setDaemon(true);return t;}); s.f=b->Stub.ok("{\"clauses\":[]}","stop",3000); Thread w2=Thread.ofPlatform().daemon().start(()->run("caller interrupted after 300 ms",s,()->reviews(m(s,Duration.ofMillis(5000)),ex2,true).all(FIVE,"p"))); Thread.sleep(300); w2.interrupt(); w2.join(8000);
    }
    System.out.println("== loop whose exit never comes true"); try(Stub s=new Stub(b->Stub.ok(b.contains("critic")?"0.1":"draft "+b.length()))){
      AtomicInteger n=new AtomicInteger(); var loop=AgenticServices.loopBuilder(One.class).subAgents(AgenticServices.agentBuilder(A1.class).chatModel(m(s,Duration.ofSeconds(2))).build(),AgenticServices.agentBuilder(A2.class).chatModel(m(s,Duration.ofSeconds(2))).build()).maxIterations(3).exitCondition(x->{n.incrementAndGet(); return false;}).outputKey("o").build();
      run("maxIterations 3",s,()->loop.go("t")); System.out.println("     condition asked "+n);
      var forever=AgenticServices.loopBuilder(One.class).subAgents(AgenticServices.agentBuilder(A1.class).chatModel(new Metered(m(s,Duration.ofSeconds(2)),1,8)).build(),AgenticServices.agentBuilder(A2.class).chatModel(new Metered(m(s,Duration.ofSeconds(2)),1,8)).build()).outputKey("o").build(); run("no maxIterations, no exit condition, step cap 8 each",s,()->forever.go("t")); }
    System.out.println("== voting"); for(List<Object> v: List.of(List.<Object>of("NO","YES","NO","YES"),List.<Object>of("YES","NO"),List.<Object>of("NO"))) System.out.println("  majority"+v+" = "+VotingStrategy.majority().aggregate(v)); try{ VotingStrategy.majority().aggregate(Arrays.asList("YES",null)); }catch(Exception e){ ex("majority[YES,null]",e);} 
    System.out.println("== one agent, chatModel(scope -> ...), two runs at once"); try(Stub s=new Stub(b->Stub.ok("y","stop",1))){
      ConcurrentHashMap<String,Metered> ms=new ConcurrentHashMap<>(); var agent=AgenticServices.agentBuilder(A1.class).chatModel(sc->ms.get(sc.readState("x","").split("#")[0])).build(); var seq=AgenticServices.sequenceBuilder(One.class).subAgents(agent).outputKey("o").build(); for(String r:List.of("A","B")) ms.put(r,new Metered(m(s,Duration.ofSeconds(2)),1,100000));
      try(var e=Executors.newVirtualThreadPerTaskExecutor()){ for(int i=0;i<2000;i++) for(String r:List.of("A","B")) { String x=r+"#"+i; e.submit(()->seq.go(x)); } } System.out.println("  2000 calls each; charged to A "+ms.get("A").calls+", to B "+ms.get("B").calls); }
    System.out.println("== building per run"); try(Stub s=new Stub(b->Stub.ok("{\"clauses\":[]}"))){ var mm=m(s,Duration.ofSeconds(2)); for(int k=0;k<3;k++){ long t=System.nanoTime(); for(int i=0;i<200;i++) reviews(mm,null,true); System.out.println("  "+(System.nanoTime()-t)/200/1000+" us each"); } }
    System.exit(0);
  }
}
