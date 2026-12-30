import dev.langchain4j.model.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.model.chat.request.*; import dev.langchain4j.model.chat.response.*; import dev.langchain4j.exception.*; import dev.langchain4j.data.message.*;
import java.util.*; 
/** One run's own view of the model: reserve, send, settle, retry, and errors in our own words. */
public class Metered implements ChatModel {
  public static class Refused extends NonRetriableException { Refused(String m){ super(m);} }
  public static class Failed extends LangChain4jException { public final String kind; Failed(String k,String m){ super(m); kind=k; } }
  final ChatModel model; final double budget; final int maxCalls; int calls; double spent,inFlight; final List<String> trace=Collections.synchronizedList(new ArrayList<>());
  Metered(ChatModel model,double budget,int maxCalls){ this.model=model;this.budget=budget;this.maxCalls=maxCalls; }
  @Override public ChatRequestParameters defaultRequestParameters(){ return model.defaultRequestParameters(); }
  @Override public Set<Capability> supportedCapabilities(){ return model.supportedCapabilities(); }
  @Override public ChatResponse doChat(ChatRequest q){
    for(int attempt=1;;attempt++){ double worst=worst(q); reserve(worst); double charge=worst; long t=System.nanoTime(); String out="ERROR";
      try { ChatResponse r=model.chat(q); var u=r.tokenUsage(); charge=(u.inputTokenCount()*0.10+u.outputTokenCount()*0.50)/1e6; out="OK "+r.finishReason()+" in="+u.inputTokenCount()+" out="+u.outputTokenCount(); return r; }
      catch(RuntimeException e){ boolean again=e instanceof RetriableException && !(e instanceof TimeoutException) && attempt<3; out=e.getClass().getSimpleName(); if(!again) throw new Failed(out,"the model failed: "+out); }
      finally { settle(worst,charge); trace.add(out+" $"+String.format("%.6f",charge)+" "+(System.nanoTime()-t)/1000000+" ms"); } 
      try{ Thread.sleep(50L*attempt);}catch(InterruptedException e){ Thread.currentThread().interrupt(); throw new Failed("CANCELLED","interrupted"); } } }
  synchronized void reserve(double w){ if(calls>=maxCalls){ trace.add("REFUSED STEPS"); throw new Refused("the run has used its "+maxCalls+" model calls"); } if(!(spent+inFlight+w<=budget)){ trace.add("REFUSED BUDGET"); throw new Refused("the budget doesn't cover this call"); } calls++; inFlight+=w; }
  synchronized void settle(double w,double c){ inFlight-=w; spent+=c; }
  static double worst(ChatRequest q){ long b=300; for(ChatMessage m:q.messages()) b+=m.toString().getBytes().length; return (b*0.10+q.parameters().maxOutputTokens()*0.50)/1e6; }
}
