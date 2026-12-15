package org.entcore.broker.client;

import io.nats.vertx.NatsClient;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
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

import static org.junit.Assert.assertEquals;

/**
 * A subject added dynamically (broker.add) is listened to by every instance when it is a broadcast subject,
 * so that a registration reaches every JVM; by one instance of the queue group otherwise.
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
    public void timelineRegistrationsAreBroadcastByDefault() {
        final TestClient client = new TestClient(vertx);

        client.subscribeDynamic("timeline.notification.register");
        client.subscribeDynamic("timeline.notification.register.batch");
        client.subscribeDynamic("timeline.i18n.register");

        assertEquals(Arrays.asList("timeline.notification.register", "timeline.notification.register.batch",
                "timeline.i18n.register"), subscribed);
    }

    @Test
    public void otherSubjectsUseTheQueueGroup() {
        final TestClient client = new TestClient(vertx);

        client.subscribeDynamic("timeline.notification.send");

        assertEquals(Collections.singletonList("timeline.notification.send|entcore"), subscribed);
    }

    @Test
    public void broadcastSubjectsComeFromTheConfiguration() {
        vertx.getOrCreateContext().config()
                .put("broadcast-subjects", new JsonArray().add("custom.register"));
        final TestClient client = new TestClient(vertx);

        client.subscribeDynamic("custom.register");
        client.subscribeDynamic("timeline.notification.register");

        assertEquals(Arrays.asList("custom.register", "timeline.notification.register|entcore"), subscribed);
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
