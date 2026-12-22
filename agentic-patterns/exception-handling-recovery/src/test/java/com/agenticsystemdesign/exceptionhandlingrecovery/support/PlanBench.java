package com.agenticsystemdesign.exceptionhandlingrecovery.support;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelGateway;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelResponse;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.Price;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.Retry;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ScriptedModel;
import com.agenticsystemdesign.exceptionhandlingrecovery.naive.NaiveOrganiser;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Organiser;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanActivitiesImpl;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow.PlanInput;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflowImpl;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.Spend;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Fault;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Kind;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Operation;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook.Line;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Suppliers;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.failure.CanceledFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.json.JsonMapper;

/** Plans as plain objects: Temporal in memory, a scripted model, and the real suppliers' book in a temporary file. */
public final class PlanBench implements AutoCloseable {

    public static final String WISHES = "Our spring outing. One of us uses a wheelchair, and two are coeliac, so lunch "
            + "has to be gluten-free.";
    /** Both gluten-free kitchens say no. */
    public static final PlanRequest MARCH_13 = new PlanRequest(LocalDate.of(2027, 3, 13), 40, WISHES);
    /** The Mill Kitchen says no, Green Table doesn't. */
    public static final PlanRequest MARCH_20 = new PlanRequest(LocalDate.of(2027, 3, 20), 40, WISHES);
    public static final Spend.Limits LIMITS = new Spend.Limits(0.02, 12, 0.001, 3);
    /** What the model ticks for {@link #WISHES}, and the words it says it read that in. */
    public static final Map<Requirement, String> NEEDS = Map.of(
            Requirement.STEP_FREE, "One of us uses a wheelchair", Requirement.WHEELCHAIR_LIFT, "uses a wheelchair",
            Requirement.GLUTEN_FREE, "two are coeliac, so lunch has to be gluten-free");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public final ScriptedModel model = new ScriptedModel();
    public final SupplierBook book;
    public final Faults faults;
    /** Wrapped around every call to a supplier, so that a test can hold one at the right moment. */
    public volatile BiFunction<String, Supplier<Answer>, Answer> aroundBook = (supplier, call) -> call.get();
    public volatile BiFunction<String, Supplier<Answer>, Answer> aroundCancel = (supplier, call) -> call.get();

    private final Path file;
    private final NaiveOrganiser naive;
    private final TestWorkflowEnvironment temporal = TestWorkflowEnvironment.newInstance();
    private int plans;

    public PlanBench() {
        try {
            file = Files.createTempDirectory("suppliers").resolve("suppliers.jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        book = new SupplierBook(file, JSON);
        faults = new Faults(book);
        Suppliers suppliers = new Suppliers() {
            @Override
            public Answer book(String key, String supplier, LocalDate day, int people) {
                return aroundBook.apply(supplier, () -> faults.book(key, supplier, day, people));
            }

            @Override
            public Answer cancel(String key, String supplier) {
                return aroundCancel.apply(supplier, () -> faults.cancel(key, supplier));
            }
        };
        Organiser organiser = new Organiser(new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8_192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2))), JSON);
        naive = new NaiveOrganiser(organiser, suppliers);
        modelTicks(NEEDS);
        Worker worker = temporal.newWorker(PlanWorkflow.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(PlanWorkflowImpl.class);
        worker.registerActivitiesImplementations(new PlanActivitiesImpl(organiser, suppliers));
        temporal.start();
    }

    public void modelTicks(Map<Requirement, String> needs) {
        model.respondWith(request -> request.purpose().equals("read") ? ticks(request, needs)
                : ScriptedModel.reply("(what the model makes of the notes)"));
    }

    /** A complete answer to the question that was asked, with these items ticked. */
    public static ModelResponse ticks(ModelRequest request, Map<Requirement, String> needs) {
        return ScriptedModel.reply(StreamSupport.stream(
                        request.responseSchema().path("required").spliterator(), false)
                .map(item -> Requirement.valueOf(item.stringValue()))
                .map(item -> "\"%s\": {\"says\": \"%s\", \"needed\": %s}".formatted(item,
                        needs.getOrDefault(item, "nothing"), needs.containsKey(item)))
                .collect(Collectors.joining(", ", "{", "}")));
    }

    /** {@code times} 99 stands for "for good". */
    public void fault(String supplier, Operation operation, Kind kind, int times) {
        faults.arm(new Fault(supplier, operation, kind, times, 0));
    }

    /** The agent without the pattern. */
    public String naive(PlanRequest request) {
        return naive.organise(new Run("naive", 0.02, 12), request);
    }

    /** One plan, from start to close. */
    public PlanView plan(PlanRequest request) {
        return untilClosed(start(request, LIMITS));
    }

    public WorkflowStub start(PlanRequest request, Spend.Limits limits) {
        WorkflowClient client = temporal.getWorkflowClient();
        PlanWorkflow plan = client.newWorkflowStub(PlanWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId("plan-" + ++plans).setTaskQueue(PlanWorkflow.TASK_QUEUE).build());
        WorkflowClient.start(plan::organise, new PlanInput(request, limits));
        return WorkflowStub.fromTyped(plan);
    }

    public static PlanView untilClosed(WorkflowStub plan) {
        try {
            plan.getResult(90, TimeUnit.SECONDS, Void.class);
        } catch (TimeoutException e) { // a bug in the workflow blocks its plan for ever
            throw new AssertionError("the plan hasn't closed", e);
        } catch (WorkflowFailedException e) {
            if (!(e.getCause() instanceof CanceledFailure)) { // how a plan that was called off closes
                throw e;
            }
        }
        return plan.query("view", PlanView.class);
    }

    /** Everything Temporal has on record about a plan. */
    public String history(WorkflowStub plan) {
        return temporal.getWorkflowClient().fetchHistory(plan.getExecution().getWorkflowId()).toJson(false);
    }

    /** What is really booked, whatever anybody was told. */
    public List<String> standing() {
        return book.standing().stream().map(Line::supplier).toList();
    }

    /** Every change the suppliers made, in order: "BOOKED ST_ANNES". */
    public List<String> changes() {
        try {
            return Files.readAllLines(file).stream().map(line -> JSON.readValue(line, Line.class))
                    .map(line -> line.fate() + " " + line.supplier()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<String> questions() {
        return model.received().stream().map(request -> request.messages().getLast().content()).toList();
    }

    public void reset() {
        faults.clear();
        book.reset();
        model.reset();
        modelTicks(NEEDS);
    }

    @Override
    public void close() {
        temporal.close();
    }
}
