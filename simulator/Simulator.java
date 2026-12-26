import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Usage: java Simulator.java [orders] [riders]
public class Simulator {
    static final String BASE = "https://tomato-live-5ms3.onrender.com";
    static final double LAT = 12.9716, LNG = 77.5946;
    static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30)).build();
    static final ExecutorService POOL = Executors.newVirtualThreadPerTaskExecutor();

    static final Map<String, Long> readyAt = new ConcurrentHashMap<>();
    static final Map<String, String> assigned = new ConcurrentHashMap<>();
    static final Map<String, AtomicInteger> held = new ConcurrentHashMap<>();
    static final Set<String> created = ConcurrentHashMap.newKeySet();
    static final Set<String> delivered = ConcurrentHashMap.newKeySet();
    static final Queue<Long> waits = new ConcurrentLinkedQueue<>();
    static final Map<String, AtomicInteger> errors = new ConcurrentHashMap<>();
    static final AtomicInteger doubles = new AtomicInteger();
    static final AtomicInteger maxHeld = new AtomicInteger();
    static volatile boolean running = true;
    static String secret, customer, restaurant;

    record Reply(int status, String body) {
        boolean ok() { return status == 200; }
    }

    static Reply call(String method, String path, String body, String token, String... headers) {
        try {
            var b = HttpRequest.newBuilder(URI.create(BASE + path))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
            if (token != null) b.header("Authorization", "Bearer " + token);
            if (headers.length > 0) b.headers(headers);
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(r.statusCode(), r.body());
        } catch (Exception e) {
            return new Reply(0, e.getClass().getSimpleName());
        }
    }

    static Reply checked(String step, Reply r) {
        if (!r.ok()) {
            String key = step + " " + r.status() + " "
                    + r.body().substring(0, Math.min(90, r.body().length()));
            errors.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        }
        return r;
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"?([^\",}\\]]+)").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static List<String> objects(String json, String array) {
        List<String> out = new ArrayList<>();
        Matcher a = Pattern.compile("\"" + array + "\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(json);
        if (a.find()) {
            Matcher o = Pattern.compile("\\{[^{}]*\\}").matcher(a.group(1));
            while (o.find()) out.add(o.group());
        }
        return out;
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static String status(String orderId, String status, String token) {
        return checked(status, call("POST", "/api/orders/" + orderId + "/status",
                "{\"status\":\"" + status + "\"}", token)).body();
    }

    static void order() {
        String body = "{\"customerName\":\"Sim\",\"total\":250,\"latitude\":" + jitter(LAT)
                + ",\"longitude\":" + jitter(LNG) + "}";
        Reply r = checked("create", call("POST", "/api/orders", body, customer,
                "Idempotency-Key", UUID.randomUUID().toString()));
        if (!r.ok()) return;
        String id = field(r.body(), "id");
        created.add(id);
        try {
            String pay = "{\"id\":\"evt_" + UUID.randomUUID()
                    + "\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":" + id + ",\"amount\":250}}";
            long t = System.currentTimeMillis() / 1000;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String sig = HexFormat.of().formatHex(mac.doFinal((t + "." + pay).getBytes(StandardCharsets.UTF_8)));
            if (!checked("payment", call("POST", "/api/payments/webhook", pay, null,
                    "X-Signature", "t=" + t + ",v1=" + sig)).ok()) return;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        status(id, "ACCEPTED", restaurant);
        readyAt.put(id, System.currentTimeMillis());
        status(id, "READY", restaurant);
    }

    static double jitter(double v) {
        return v + (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.02;
    }

    static void rider(String riderId, String token) {
        AtomicInteger mine = held.computeIfAbsent(riderId, k -> new AtomicInteger());
        long lastPing = 0;
        sleep(ThreadLocalRandom.current().nextInt(3000));
        while (running) {
            if (System.currentTimeMillis() - lastPing >= 5000) {
                lastPing = System.currentTimeMillis();
                checked("ping", call("POST", "/api/riders/" + riderId + "/location",
                        "{\"latitude\":" + jitter(LAT) + ",\"longitude\":" + jitter(LNG) + "}", token));
            }
            Reply offers = checked("offers", call("GET", "/api/riders/" + riderId + "/offers", null, token));
            if (offers.ok()) {
                for (String offer : objects(offers.body(), "offers")) {
                    accept(riderId, token, field(offer, "offer_id"), field(offer, "order_id"), mine);
                }
            }
            sleep(3000);
        }
    }

    static void accept(String riderId, String token, String offerId, String orderId, AtomicInteger mine) {
        String path = "/api/riders/" + riderId + "/offers/" + offerId + "/accept";
        // Send the same accept twice at once to provoke a race.
        var first = CompletableFuture.supplyAsync(() -> call("POST", path, null, token), POOL);
        var second = CompletableFuture.supplyAsync(() -> call("POST", path, null, token), POOL);
        int wins = (first.join().ok() ? 1 : 0) + (second.join().ok() ? 1 : 0);
        if (wins == 0) {
            checked("accept", first.join());
            return;
        }
        boolean taken = assigned.putIfAbsent(orderId, riderId) != null;
        if (wins > 1 || taken) doubles.incrementAndGet();
        maxHeld.accumulateAndGet(mine.incrementAndGet(), Math::max);
        Long start = readyAt.get(orderId);
        if (start != null) waits.add(System.currentTimeMillis() - start);

        POOL.submit(() -> {
            sleep(8000);
            status(orderId, "PICKED_UP", token);
            sleep(4000);
            mine.decrementAndGet();
            Reply r = checked("DELIVERED", call("POST", "/api/orders/" + orderId + "/status",
                    "{\"status\":\"DELIVERED\"}", token));
            if (r.ok()) delivered.add(orderId);
        });
    }

    public static void main(String[] args) {
        int orders = args.length > 0 ? Integer.parseInt(args[0]) : 200;
        int riders = args.length > 1 ? Integer.parseInt(args[1]) : 100;
        secret = new String(System.console().readPassword("Webhook secret: "));

        System.out.println("Creating " + riders + " riders (the server may need a minute to wake)...");
        Reply actors = call("POST", "/api/eval/actors", "{\"riders\":" + riders
                + ",\"restaurants\":1,\"customers\":1,\"rider_capacity\":2,\"near\":{\"lat\":" + LAT
                + ",\"lng\":" + LNG + "}}", null);
        if (!actors.ok()) {
            System.out.println("Could not create actors: " + actors.status() + " " + actors.body());
            return;
        }
        customer = field(objects(actors.body(), "customers").get(0), "token");
        restaurant = field(objects(actors.body(), "restaurants").get(0), "token");
        for (String r : objects(actors.body(), "riders")) {
            String id = field(r, "id"), token = field(r, "token");
            POOL.submit(() -> rider(id, token));
        }

        System.out.println("Sending " + orders + " orders over 2 minutes...");
        for (int i = 0; i < orders; i++) {
            POOL.submit(Simulator::order);
            sleep(120_000L / orders);
        }

        long end = System.currentTimeMillis() + 180_000;
        while (System.currentTimeMillis() < end && delivered.size() < orders) {
            sleep(10_000);
            System.out.println("created " + created.size() + ", assigned " + assigned.size()
                    + ", delivered " + delivered.size());
        }
        running = false;

        // Clean up orders nobody took, so the scheduler stops retrying them.
        for (String id : created) {
            if (!assigned.containsKey(id)) {
                call("POST", "/api/orders/" + id + "/status", "{\"status\":\"CANCELLED\"}", restaurant);
            }
        }

        List<Long> w = new ArrayList<>(waits);
        Collections.sort(w);
        System.out.println("\n===== RESULT =====");
        System.out.println("Orders requested : " + orders);
        System.out.println("Created          : " + created.size());
        System.out.println("Assigned         : " + assigned.size());
        System.out.println("Delivered        : " + delivered.size());
        System.out.println("Double assigned  : " + doubles.get());
        System.out.println("Max per rider    : " + maxHeld.get() + " (limit 2)");
        if (!w.isEmpty()) {
            System.out.println("READY to accept  : median " + w.get(w.size() / 2) / 1000.0
                    + " s, slowest " + w.get(w.size() - 1) / 1000.0 + " s");
        }
        errors.entrySet().stream()
                .sorted((a, b) -> b.getValue().get() - a.getValue().get()).limit(10)
                .forEach(e -> System.out.println("ERROR x" + e.getValue() + ": " + e.getKey()));
        System.exit(0);
    }
}
