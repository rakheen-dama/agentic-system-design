package com.agenticsystemdesign.a2a.desk.partner;

import com.agenticsystemdesign.a2a.run.Run;
import java.util.Map;
import java.util.function.Supplier;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;

/**
 * The side without the pattern: a retry around "send this order", as one would wrap any call. It trusts two things it
 * can't know: that an order without an answer wasn't taken, and that "completed" means "as ordered".
 */
public final class TrustingCaller {

    private TrustingCaller() { }

    /** @param order builds the message; each time with a fresh id, which is what the SDK does unless told otherwise */
    public static boolean arranged(Partner partner, Supplier<Message> order, Run run) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            Message message = order.get();
            run.record("SEND", Map.of("messageId", message.messageId()));
            Reply reply = partner.send(message);
            if (reply instanceof Reply.Seen(Task task) && task.status().state().isFinal()) {
                return task.status().state() == TaskState.TASK_STATE_COMPLETED;
            }
            run.record("LOST", Map.of("why", reply instanceof Reply.Lost(String why, Task _) ? why : "no result"));
        }
        return false;
    }
}
