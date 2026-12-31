package org.entcore.session;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import org.entcore.common.session.SessionRecreationRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;

/** Calls the listener through the event bus, with the messages that the broker sends. */
@RunWith(VertxUnitRunner.class)
public class SessionBrokerListenerImplTest {

    private Vertx vertx;
    private SessionBrokerListenerImpl listener;

    /** AuthManager whose sessions are in memory */
    private static class StubAuthManager extends AuthManager {
        @Override
        public Future<JsonObject> findBySessionId(final String sessionId) {
            if (!"s1".equals(sessionId)) {
                return Future.failedFuture("unknown");
            }
            return Future.succeededFuture(new JsonObject()
                .put("userId", "u1")
                .put("firstName", "Ada")
                .put("lastName", "Lovelace")
                .put("login", "ada")
                .put("structures", new JsonArray().add("struct1"))
                .put("structureNames", new JsonArray().add("Ecole1"))
                .put("groupsIds", new JsonArray().add("g1"))
                .put("authorizedActions", new JsonArray().add(new JsonObject()
                    .put("name", "action.name").put("displayName", "action.display").put("type", "SECURED_ACTION_WORKFLOW"))));
        }

        @Override
        public Future<JsonObject> recreateSession(final SessionRecreationRequest request) {
            return Future.succeededFuture(new JsonObject()
                .put("_id", request.getUserId() + "/" + request.getSessionId() + "/" + request.isRefreshOnly()));
        }

        @Override
        public Future<List<String>> refreshAllSessions(final String userId) {
            return Future.succeededFuture(Arrays.asList("s1", "s2"));
        }
    }

    @Before
    public void setUp(final TestContext context) {
        vertx = Vertx.vertx();
        final AuthManager manager = new StubAuthManager();
        manager.init(vertx, vertx.getOrCreateContext());
        listener = new SessionBrokerListenerImpl(manager);
    }

    @After
    public void tearDown(final TestContext context) {
        vertx.close().onComplete(context.asyncAssertSuccess());
    }

    private Future<JsonObject> call(final String address, final JsonObject request) {
        return listener.start()
            .compose(started -> vertx.eventBus().request(address, request.encode().getBytes()))
            .map(reply -> new JsonObject(reply.body().toString()));
    }

    private void assertInvalid(final TestContext context, final String address, final JsonObject request) {
        call(address, request).onComplete(context.asyncAssertFailure(th -> {
            context.assertEquals("request.parameters.invalid", th.getMessage());
            context.assertEquals(400, ((ReplyException) th).failureCode());
        }));
    }

    @Test
    public void shouldFindSessionById(final TestContext context) {
        call("session.find", new JsonObject().put("sessionId", "s1")).onComplete(context.asyncAssertSuccess(reply -> {
            context.assertNull(reply.getValue("err"));
            final JsonObject session = reply.getJsonObject("response").getJsonObject("session");
            context.assertEquals("s1", session.getString("sessionId"));
            context.assertEquals("u1", session.getString("userId"));
            context.assertEquals("Ada", session.getString("firstName"));
            context.assertEquals("Lovelace", session.getString("lastName"));
            context.assertEquals("ada", session.getString("login"));
            context.assertEquals(false, session.getBoolean("superAdmin"));
            final JsonObject action = session.getJsonArray("authorizedActions").getJsonObject(0);
            context.assertEquals("action.name", action.getString("name"));
            context.assertEquals("action.display", action.getString("displayName"));
            context.assertEquals("SECURED_ACTION_WORKFLOW", action.getString("type"));
            final JsonObject structure = session.getJsonArray("structures").getJsonObject(0);
            context.assertEquals("struct1", structure.getString("id"));
            context.assertEquals("Ecole1", structure.getString("name"));
            context.assertEquals("g1", session.getJsonArray("groups").getJsonObject(0).getString("id"));
        }));
    }

    @Test
    public void shouldFailWhenSessionIsUnknown(final TestContext context) {
        call("session.find", new JsonObject().put("sessionId", "other")).onComplete(context.asyncAssertFailure(th ->
            context.assertEquals("session.not.found", th.getMessage())));
    }

    @Test
    public void shouldRejectFindWithoutAuthenticationData(final TestContext context) {
        assertInvalid(context, "session.find", new JsonObject().put("path", "/blog"));
    }

    @Test
    public void shouldRejectRefreshWithoutSessionId(final TestContext context) {
        assertInvalid(context, "session.refresh", new JsonObject().put("userId", "u1"));
    }

    @Test
    public void shouldRejectRefreshAllWithoutUserId(final TestContext context) {
        assertInvalid(context, "session.refreshAll", new JsonObject());
    }

    @Test
    public void shouldRefreshSession(final TestContext context) {
        call("session.refresh", new JsonObject().put("userId", "u1").put("sessionId", "s1").put("refreshOnly", true))
            .onComplete(context.asyncAssertSuccess(reply ->
                context.assertEquals("u1/s1/true", reply.getJsonObject("response").getString("sessionId"))));
    }

    @Test
    public void shouldRefreshAllSessions(final TestContext context) {
        call("session.refreshAll", new JsonObject().put("userId", "u1")).onComplete(context.asyncAssertSuccess(reply ->
            context.assertEquals(new JsonArray().add("s1").add("s2"),
                reply.getJsonObject("response").getJsonArray("sessionIds"))));
    }

    @Test
    public void shouldRegisterItsSubjectsWithTheBroker(final TestContext context) {
        final Async subjects = context.async(3);
        vertx.eventBus().consumer("broker.add", message -> {
            if (message.replyAddress() != null) {
                context.assertTrue(Arrays.asList("session.find", "session.refresh", "session.refreshAll")
                    .contains(message.body().toString()));
                message.reply(new JsonObject().put("ok", true));
                subjects.countDown();
            }
        });
        listener.start().onComplete(context.asyncAssertSuccess());
    }

    @Test
    public void shouldStopListening(final TestContext context) {
        call("session.refreshAll", new JsonObject().put("userId", "u1"))
            .compose(reply -> listener.stop())
            .compose(stopped -> vertx.eventBus().request("session.refreshAll", new JsonObject().put("userId", "u1").encode().getBytes()))
            .onComplete(context.asyncAssertFailure());
    }
}
