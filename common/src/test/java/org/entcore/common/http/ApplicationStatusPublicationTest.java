package org.entcore.common.http;

import io.edifice.application.events.ApplicationNatsServicePublisher;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.time.Instant;

/**
 * The start status must reach the broker with an ISO-8601 timestamp, the format the Quarkus listeners read.
 */
@RunWith(VertxUnitRunner.class)
public class ApplicationStatusPublicationTest {

    private Vertx vertx;

    @Before
    public void setUp() {
        vertx = Vertx.vertx();
    }

    @After
    public void tearDown(TestContext context) {
        vertx.close(context.asyncAssertSuccess());
    }

    @Test
    public void notifyStarted_sendsIsoTimestamp(TestContext context) {
        final Async async = context.async();
        vertx.eventBus().<JsonObject>consumer("broker.publish", message -> {
            final JsonObject body = message.body();
            context.assertEquals("application.timeline.start", body.getString("subject"));
            final JsonObject status = new JsonObject(body.getString("message"));
            context.assertEquals("Timeline", status.getString("application"));
            context.assertEquals("node-1", status.getString("nodeId"));
            final Object timestamp = status.getValue("timestamp");
            context.assertTrue(timestamp instanceof String, "timestamp must be a string, got " + timestamp);
            Instant.parse((String) timestamp);
            async.complete();
        });

        new ApplicationNatsServicePublisher(vertx)
                .notifyStarted(BaseServer.applicationStatus("Timeline", "node-1"), "timeline");
    }
}
