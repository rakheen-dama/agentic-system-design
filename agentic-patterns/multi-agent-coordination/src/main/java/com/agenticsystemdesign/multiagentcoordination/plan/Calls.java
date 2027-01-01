package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The one place where a call to a model can go wrong, whoever asked. A failure is an answer too. */
public final class Calls {

    private static final Logger LOG = LoggerFactory.getLogger(Calls.class);

    private Calls() { }

    public static <T> T ask(Callable<T> call, Function<String, T> failed) {
        try {
            return Objects.requireNonNull(call.call());
        } catch (ModelException away) { // a time limit as well
            return failed.apply("no answer from the model");
        } catch (LimitException refused) { // nothing was sent
            return failed.apply(refused.limit() == LimitException.Limit.CONTEXT
                    ? "what it would have to read is too long for the model" : "the run's steps or its budget are used up");
        } catch (Throwable ours) { // an Error as well: nobody else would report this part
            logOurs(ours);
            return failed.apply("a mistake in the program");
        }
    }

    /** Its class and where it was, never its text: that may quote a letter or an address. */
    static void logOurs(Throwable mistake) {
        StackTraceElement[] trace = mistake.getStackTrace();
        LOG.error("a mistake of ours: {} at {}", mistake.getClass().getName(), trace.length > 0 ? trace[0] : "?");
    }
}
