package org.entcore.broker.client;

import io.nats.vertx.NatsClient;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.DeliveryOptions;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A subject added dynamically (broker.add) is listened to by every instance when the listener asks for it (header
 * "broadcast") or when it is a broadcast subject of the configuration, so that a registration reaches every JVM;
 * by one instance of the queue group otherwise.
 */
public class DynamicSubscriptionTest {

    private Vertx vertx;
    /** Calls to subscribe: "subject" without queue group, "subject|queue" with one */
    private final List<String> subscribed = new ArrayList<>();

    @Before
    public void setUp() {
        vertx = Vertx.vertx();
    }

    @After
    public void tearDown() {
        vertx.close();
    }

    @Test
    public void subjectWithTheBroadcastHeaderIsListenedToByEveryInstance() throws Exception {
        final TestClient client = new TestClient(vertx);

        add(client, "custom.register", true);

        assertEquals(Collections.singletonList("custom.register"), subscribed);
    }

    @Test
    public void subjectWithoutTheHeaderUsesTheQueueGroup() throws Exception {
        final TestClient client = new TestClient(vertx);

        add(client, "timeline.notification.send", false);

        assertEquals(Collections.singletonList("timeline.notification.send|entcore"), subscribed);
    }

    @Test
    public void timelineRegistrationsAreBroadcastByDefault() throws Exception {
        final TestClient client = new TestClient(vertx);

        add(client, "timeline.notification.register", false);
        add(client, "timeline.notification.register.batch", false);
        add(client, "timeline.i18n.register", false);

        assertEquals(Arrays.asList("timeline.notification.register", "timeline.notification.register.batch",
                "timeline.i18n.register"), subscribed);
    }

    @Test
    public void broadcastSubjectsComeFromTheConfiguration() throws Exception {
        vertx.getOrCreateContext().config()
                .put("broadcast-subjects", new JsonArray().add("custom.register"));
        final TestClient client = new TestClient(vertx);

        add(client, "custom.register", false);
        add(client, "timeline.notification.register", false);

        assertEquals(Arrays.asList("custom.register", "timeline.notification.register|entcore"), subscribed);
    }

    /** Sends the subject to broker.add as a listener does, and waits for the answer of the broker */
    private void add(final TestClient client, final String subject, final boolean broadcast) throws Exception {
        client.listenDynamicSubjectRegistration();
        final DeliveryOptions options = new DeliveryOptions();
        if (broadcast) {
            options.addHeader(AbstractNATSBrokerClient.BROADCAST_HEADER, "true");
        }
        final Object reply = vertx.eventBus().request("broker.add", subject, options)
                .toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS).body();
        assertTrue(((JsonObject) reply).getBoolean("ok"));
    }

    private NatsClient recordingNatsClient() {
        return (NatsClient) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{NatsClient.class},
                (proxy, method, args) -> {
                    if ("subscribe".equals(method.getName())) {
                        subscribed.add(args.length == 2 ? (String) args[0] : args[0] + "|" + args[1]);
                        return Future.succeededFuture();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private class TestClient extends AbstractNATSBrokerClient {
        private final NatsClient natsClient = recordingNatsClient();

        TestClient(final Vertx vertx) {
            super(vertx);
        }

        @Override
        protected NatsClient getNatsClientForSubject(final String subject) {
            return natsClient;
        }

        @Override
        protected List<NatsClient> getAllNatsClients() {
            return Collections.singletonList(natsClient);
        }

        @Override
        protected String getQueueName() {
            return "entcore";
        }
    }
}
