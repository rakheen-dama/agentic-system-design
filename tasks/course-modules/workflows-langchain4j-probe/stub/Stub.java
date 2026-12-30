import com.sun.net.httpserver.*;
import java.net.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.concurrent.*; import java.util.function.*;
/** An Ollama that says what it is told to, and keeps what it was sent. */
public class Stub implements AutoCloseable {
  record R(int status, String body, long delayMs) {}
  final HttpServer s; final List<String> got = new CopyOnWriteArrayList<>(); volatile Function<String,R> f; final Set<String> brokenPipes = ConcurrentHashMap.newKeySet();
  final java.util.concurrent.atomic.AtomicInteger now=new java.util.concurrent.atomic.AtomicInteger(), max=new java.util.concurrent.atomic.AtomicInteger();
  Stub(Function<String,R> f) throws Exception { this.f=f; s=HttpServer.create(new InetSocketAddress("127.0.0.1",0),50); s.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    s.createContext("/", x -> { String b=new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8); got.add(b);
      int n=now.incrementAndGet(); max.accumulateAndGet(n,Math::max);
      try { R r=this.f.apply(b); if(r.delayMs>0) Thread.sleep(r.delayMs); byte[] o=r.body.getBytes(StandardCharsets.UTF_8); x.getResponseHeaders().add("Content-Type","application/json"); x.sendResponseHeaders(r.status,o.length); x.getResponseBody().write(o); x.close(); }
      catch(Exception e){ brokenPipes.add(b);} finally { now.decrementAndGet(); } }); s.start(); }
  String url(){ return "http://127.0.0.1:"+s.getAddress().getPort(); }
  static R ok(String c){ return ok(c,"stop",0);} static R ok(String c,String done,long d){ return new R(200,"{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":"+q(c)+"},\"done\":true,\"done_reason\":\""+done+"\",\"prompt_eval_count\":100,\"prompt_eval_cached_count\":40,\"eval_count\":10}",d);} 
  static String q(String s){ return "\""+s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n")+"\""; }
  public void close(){ s.stop(0);} }
