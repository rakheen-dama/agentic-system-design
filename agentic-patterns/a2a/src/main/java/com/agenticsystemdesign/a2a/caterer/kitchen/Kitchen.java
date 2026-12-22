package com.agenticsystemdesign.a2a.caterer.kitchen;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** The fake kitchen: its dishes, what it runs out of, and the diary with the places it holds. */
@Component
public class Kitchen {

    private static final LocalDate NO_CHICKPEAS = LocalDate.parse("2027-03-12");

    private static final Dish CURRY = new Dish("MA2", "Chickpea and spinach curry", true, List.of("mustard"));
    private static final Dish LASAGNE = new Dish("MA4", "Vegetable lasagne", false, List.of("gluten", "milk"));

    private static final Map<Course, List<Dish>> DISHES = Map.of(
            Course.STARTER, List.of(
                    new Dish("ST1", "Roast tomato soup", true, List.of("celery")),
                    new Dish("ST2", "Walnut and beetroot salad", true, List.of("nuts")),
                    new Dish("ST3", "Smoked mackerel pate", false, List.of("fish", "milk")),
                    new Dish("ST4", "Leek and potato soup", false, List.of("milk", "celery"))),
            Course.MAIN, List.of(
                    new Dish("MA1", "Chicken and leek pie", false, List.of("gluten", "milk")),
                    CURRY,
                    new Dish("MA3", "Nut roast with gravy", true, List.of("nuts", "celery")),
                    LASAGNE),
            Course.DESSERT, List.of(
                    new Dish("DE1", "Apple crumble", false, List.of("gluten", "milk")),
                    new Dish("DE2", "Poached pears", true, List.of()),
                    new Dish("DE3", "Almond tart", false, List.of("nuts", "gluten", "egg")),
                    new Dish("DE4", "Coconut rice pudding", true, List.of())));

    /** A place in the diary: what an order leaves behind. */
    public record Hold(String id, String taskId, String caller, LocalDate date, int guests) { }

    private final CatererHouse.Settings settings;
    private final Map<String, Hold> diary = new ConcurrentHashMap<>();
    private final AtomicInteger holds = new AtomicInteger();

    public Kitchen(CatererHouse.Settings settings) {
        this.settings = settings;
    }

    static List<Dish> dishes(Course course) {
        return DISHES.get(course);
    }

    /** Takes a moment, then says what will be cooked: without chickpeas, the lasagne instead of the curry. */
    public MenuPlanner.Choice checkStock(MenuPlanner.Choice planned, LocalDate date) throws InterruptedException {
        Thread.sleep(settings.pace());
        return date.equals(NO_CHICKPEAS)
                ? new MenuPlanner.Choice(inStock(planned.dish()), inStock(planned.veganDish())) : planned;
    }

    private static Dish inStock(Dish dish) {
        return dish.equals(CURRY) ? LASAGNE : dish;
    }

    /** The one lasting effect of a task: a place in the diary, once per task. */
    public String hold(String taskId, String caller, MenuOrder order) {
        return diary.computeIfAbsent(taskId, id ->
                new Hold("H-" + holds.incrementAndGet(), id, caller, order.date(), order.guests())).id();
    }

    public List<Hold> diary() {
        return List.copyOf(diary.values());
    }

    /** For the demo. */
    public void clear() {
        diary.clear();
    }
}
