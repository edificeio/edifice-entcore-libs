package org.entcore.common.events;

import fr.wseduc.webutils.Either;
import io.vertx.core.AsyncResult;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.JsonObject;
import org.entcore.common.user.UserInfos;
import org.entcore.common.utils.Id;
import org.entcore.common.utils.IdObject;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class EventHelperTest {

    private static final String TYPE = "my_type";

    private EventStore store;
    private HttpServerRequest request;
    private EventHelper helper;

    @Before
    public void setUp() {
        store = mock(EventStore.class);
        request = mock(HttpServerRequest.class);
        helper = new EventHelper(store);
    }

    @Test
    public void shouldNotAddResourceIdWhenUnknown() {
        helper.onCreateResource(request, TYPE);
        verifyStored(new JsonObject().put("resource-type", TYPE));
    }

    @Test
    public void shouldNotAddEmptyResourceId() {
        helper.onCreateResource(request, TYPE, "");
        verifyStored(new JsonObject().put("resource-type", TYPE));
    }

    @Test
    public void shouldNotAddNullResourceId() {
        helper.onCreateResource(request, TYPE, (String)null);
        verifyStored(new JsonObject().put("resource-type", TYPE));
    }

    @Test
    public void shouldAddExplicitResourceId() {
        helper.onCreateResource(request, TYPE, "abc");
        verifyStored(expected("abc"));
    }

    @Test
    public void shouldAddResourceIdWithHeaders() {
        final UserInfos user = new UserInfos();
        final MultiMap headers = MultiMap.caseInsensitiveMultiMap()
            .add("User-Agent", "agent").add("X-Forwarded-For", "127.0.0.1");
        helper.onCreateResource(user, TYPE, "abc", headers);
        verify(store).createAndStoreEvent("CREATE", user, expected("abc").put("ua", "agent").put("ip", "127.0.0.1"));
    }

    @Test
    public void shouldReadMongoIdFromEither() {
        wrap(new Either.Right<String, JsonObject>(new JsonObject().put("_id", "mongo").put("id", "other")));
        verifyStored(expected("mongo"));
    }

    @Test
    public void shouldStoreSqlIdAsString() {
        wrap(new Either.Right<String, JsonObject>(new JsonObject().put("id", 42L)));
        verifyStored(expected("42"));
    }

    @Test
    public void shouldReadIdFromAsyncResult() {
        final AsyncResult<JsonObject> result = Future.succeededFuture(new JsonObject().put("_id", "mongo"));
        wrap(result);
        verifyStored(expected("mongo"));
    }

    @Test
    public void shouldReadIdBeforeHandlerModifiesResult() {
        final Handler<Either<String, JsonObject>> handler = e -> e.right().getValue().remove("_id");
        helper.onCreateResource(request, TYPE, handler)
            .handle(new Either.Right<>(new JsonObject().put("_id", "mongo")));
        verifyStored(expected("mongo"));
    }

    @Test
    public void shouldStillStoreEventWhenResultHasNoId() {
        wrap(new Either.Right<String, JsonObject>(null));
        verifyStored(new JsonObject().put("resource-type", TYPE));
    }

    @Test
    public void shouldNotStoreEventOnFailure() {
        wrap(new Either.Left<String, JsonObject>("error"));
        wrap(Future.<JsonObject>failedFuture("error"));
        verify(store, never()).createAndStoreEvent(any(), any(HttpServerRequest.class), any());
    }

    @Test
    public void shouldReadIdFromIdObject() {
        final IdObject resource = () -> new Id<IdObject, Integer>(42);
        wrap(new Either.Right<String, IdObject>(resource));
        verifyStored(expected("42"));
    }

    @Test
    public void shouldIgnoreIdObjectWithoutId() {
        final IdObject withoutId = () -> null;
        final IdObject withEmptyId = () -> new Id<IdObject, Integer>();
        assertNull(EventHelper.getResourceId(withoutId));
        assertNull(EventHelper.getResourceId(withEmptyId));
    }

    @Test
    public void shouldIgnoreUnsupportedIds() {
        assertNull(EventHelper.getResourceId(null));
        assertNull(EventHelper.getResourceId("abc"));
        assertNull(EventHelper.getResourceId(new JsonObject()));
        assertNull(EventHelper.getResourceId(new JsonObject().put("_id", new JsonObject())));
        assertEquals("1", EventHelper.getResourceId(new JsonObject().putNull("_id").put("id", 1)));
    }

    private <T> void wrap(final T result) {
        helper.onCreateResource(request, TYPE, (Handler<T>) r -> {}).handle(result);
    }

    private JsonObject expected(final String id) {
        return new JsonObject().put("resource-type", TYPE).put("resource_id", id);
    }

    private void verifyStored(final JsonObject attributes) {
        verify(store).createAndStoreEvent("CREATE", request, attributes);
    }
}
