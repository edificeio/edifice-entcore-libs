package org.entcore.session;

import fr.wseduc.webutils.request.CookieHelper;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import org.entcore.broker.api.dto.session.FindSessionRequestDTO;
import org.entcore.broker.api.dto.session.FindSessionResponseDTO;
import org.entcore.common.http.request.JsonHttpServerRequest;
import org.entcore.common.neo4j.Neo4j;
import org.entcore.common.neo4j.Neo4jResult;
import org.entcore.common.user.UserUtils;
import org.entcore.test.TestHelper;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.Neo4jContainer;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** Authentication of the requests that the services receive, by a user session or as an application (HTTP Basic). */
@RunWith(VertxUnitRunner.class)
public class SessionBrokerListenerImplTest {
    private static final String TASK_1 = "io.edifice.TaskController|first";
    private static final String TASK_2 = "io.edifice.TaskController|second";
    private static final TestHelper test = TestHelper.helper();
    @ClassRule
    public static Neo4jContainer<?> neo4jContainer = test.database().createNeo4jContainer();
    @ClassRule
    public static MongoDBContainer mongoContainer = test.database().createMongoContainer();
    private static final AuthManager manager = new AuthManager();
    private static SessionBrokerListenerImpl listener;
    private static String userId;

    @BeforeClass
    public static void setUp(TestContext context) throws Exception {
        test.initSharedData();
        test.database().initNeo4j(context, neo4jContainer);
        test.database().initMongo(context, mongoContainer);
        final JsonObject config = test.database().addNeo4jConfig(new JsonObject())
            .put("key", "test-sign-key")
            .put("broker-session-listener", false);
        test.vertx().deployVerticle(manager, new DeploymentOptions().setConfig(config))
            .compose(e -> {
                listener = new SessionBrokerListenerImpl(manager);
                return test.directory().createActiveUser("login", "password", "email@test.com");
            })
            .compose(id -> {
                userId = id;
                return createApplication("cron-job", "Basic");
            })
            .compose(e -> createApplication("oauth-app", "client_credentials"))
            .onComplete(context.asyncAssertSuccess());
    }

    @Test
    public void basicApplicationIsReturnedWithItsScopes(TestContext context) {
        listener.findSession(request(null, basic("cron-job", "secret")))
            .onComplete(context.asyncAssertSuccess(response -> {
                context.assertNull(response.getSession());
                context.assertEquals("cron-job", response.getClient().getId());
                context.assertEquals(Arrays.asList(TASK_1, TASK_2), response.getClient().getScopes());
            }));
    }

    @Test
    public void wrongSecretIsRefused(TestContext context) {
        assertRefused(context, basic("cron-job", "wrong"));
    }

    @Test
    public void applicationOfAnotherGrantTypeIsRefused(TestContext context) {
        assertRefused(context, basic("oauth-app", "secret"));
    }

    @Test
    public void userCredentialsAreRefused(TestContext context) {
        assertRefused(context, basic("login", "password"));
    }

    @Test
    public void cookieReturnsTheUserSessionWithoutClient(TestContext context) {
        findWithCookie(null).onComplete(context.asyncAssertSuccess(response -> assertUserSession(context, response)));
    }

    @Test
    public void cookieTakesPrecedenceOverBasic(TestContext context) {
        findWithCookie(basic("cron-job", "secret"))
            .onComplete(context.asyncAssertSuccess(response -> assertUserSession(context, response)));
    }

    private static void assertRefused(TestContext context, String authorization) {
        listener.findSession(request(null, authorization)).onComplete(context.asyncAssertFailure(
            error -> context.assertEquals("authentication.failed", error.getMessage())));
    }

    private static void assertUserSession(TestContext context, FindSessionResponseDTO response) {
        context.assertEquals(userId, response.getSession().getUserId());
        context.assertNull(response.getClient());
        // The JSON sent for a user must not change: some clients may not know the field
        context.assertFalse(JsonObject.mapFrom(response).containsKey("client"));
    }

    private static Future<FindSessionResponseDTO> findWithCookie(String authorization) {
        final Promise<String> sessionId = Promise.promise();
        UserUtils.createSession(test.vertx().eventBus(), userId, false, sessionId::complete);
        return sessionId.future().compose(id -> listener.findSession(request(signedCookie(id), authorization)));
    }

    private static String signedCookie(String sessionId) {
        final JsonHttpServerRequest request =
            new JsonHttpServerRequest(new JsonObject(), MultiMap.caseInsensitiveMultiMap());
        CookieHelper.getInstance().setSigned("oneSessionId", sessionId, 3600L, request);
        return request.response().headers().get("Set-Cookie").split(";")[0];
    }

    private static FindSessionRequestDTO request(String cookies, String authorization) {
        final Map<String, String> headers = new HashMap<>();
        if (authorization != null) {
            headers.put("Authorization", authorization);
        }
        return new FindSessionRequestDTO(null, cookies, headers, null, "moderation", "/moderation/api/internal/task");
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private static Future<Void> createApplication(String name, String grantType) {
        final Promise<Void> promise = Promise.promise();
        Neo4j.getInstance().execute(
            "CREATE (a:Application {name: {name}, secret: 'secret', grantType: {grantType}, scope: {scope}})",
            new JsonObject().put("name", name).put("grantType", grantType)
                .put("scope", new JsonArray().add(TASK_1).add(TASK_2)),
            Neo4jResult.validEmptyHandler(res -> {
                if (res.isRight()) {
                    promise.complete();
                } else {
                    promise.fail(res.left().getValue());
                }
            }));
        return promise.future();
    }
}
