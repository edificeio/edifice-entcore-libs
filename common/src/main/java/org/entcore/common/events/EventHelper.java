package org.entcore.common.events;

import fr.wseduc.webutils.Either;
import fr.wseduc.webutils.Utils;
import io.vertx.core.AsyncResult;
import io.vertx.core.Handler;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.JsonObject;
import io.vertx.core.logging.Logger;
import io.vertx.core.logging.LoggerFactory;
import org.entcore.common.user.UserInfos;
import org.entcore.common.utils.IdObject;

public class EventHelper {
    private static final Logger logger = LoggerFactory.getLogger(EventHelper.class);
    public static final String ACCESS_EVENT = "ACCESS";
    public static final String CREATE_EVENT = "CREATE";
    private static final String RESOURCE_TYPE_ATTRIBUTE = "resource-type";
    public static final String RESOURCE_ID_ATTRIBUTE = "resource_id";
    private final EventStore store;

    public EventHelper(final EventStore aStore) {
        this.store = aStore;
    }

    public void onAccess(final HttpServerRequest request) {
        // #WB2-1957: Skip creating ACCESS EVENT for mobile webview
        final String xApp = request.getParam("xApp");
        if ("mobile".equals(xApp)) {
            return;
        }

        try {
            store.createAndStoreEvent(ACCESS_EVENT, request);
        } catch (Exception e) {
            logger.error("ACCESS event failed", e);
        }
    }

    public void onCreateResource(final UserInfos user, final String resourceType, final MultiMap headers) {
        onCreateResource(user, resourceType, null, headers);
    }

    /**
     * @param resourceId id of the created resource, omitted from the event if null or empty
     */
    public void onCreateResource(final UserInfos user, final String resourceType, final String resourceId, final MultiMap headers) {
        try {
            final String ua = headers.get("User-Agent");
            final JsonObject attrs = createResourceAttributes(resourceType, resourceId);
            if (ua != null) {
                attrs.put("ua", ua);
            }
            final String ip = headers.get("X-Forwarded-For");
            if (Utils.isNotEmpty(ip)) {
                attrs.put("ip", ip);
            }
            store.createAndStoreEvent(CREATE_EVENT, user, attrs);
        } catch (Exception e) {
            logger.error("CREATE event failed", e);
        }
    }

    public void onCreateResource(final HttpServerRequest request, final String resourceType) {
        onCreateResource(request, resourceType, (String) null);
    }

    /**
     * @param resourceId id of the created resource, omitted from the event if null or empty
     */
    public void onCreateResource(final HttpServerRequest request, final String resourceType, final String resourceId) {
        try {
            store.createAndStoreEvent(CREATE_EVENT, request, createResourceAttributes(resourceType, resourceId));
        } catch (Exception e) {
            logger.error("CREATE event failed", e);
        }
    }

    /**
     * Wraps a handler so that a CREATE event is stored when the creation succeeds. The id of the resource is read from
     * the result of the creation (see {@link #getResourceId(Object)}).
     */
    public <T> Handler<T> onCreateResource(final HttpServerRequest request, final String resourceType, final Handler<T> handler) {
        final Handler<T> h = (r) -> {
            // Read the id first because the handler may modify the result
            final String resourceId = getResourceId(getSuccessfulResult(r));
            handler.handle(r);
            if (r instanceof AsyncResult) {
                final AsyncResult<?> tmp = (AsyncResult<?>) r;
                if (tmp.succeeded()) {
                    this.onCreateResource(request, resourceType, resourceId);
                }
            } else if (r instanceof Either) {
                final Either<?, ?> tmp = (Either<?, ?>) r;
                if (tmp.isRight()) {
                    this.onCreateResource(request, resourceType, resourceId);
                }
            }
        };
        return h;
    }

    /**
     * Reads the id of a resource from the result of its creation.
     * @param result Result of the creation: a {@link JsonObject} with a field {@code _id} or else {@code id}, or an
     * {@link IdObject}
     * @return the id as a string, null if there is none
     */
    public static String getResourceId(final Object result) {
        final Object id;
        if (result instanceof JsonObject) {
            final JsonObject resource = (JsonObject) result;
            id = resource.getValue("_id") != null ? resource.getValue("_id") : resource.getValue("id");
        } else if (result instanceof IdObject && ((IdObject) result).getId() != null) {
            id = ((IdObject) result).getId().get();
        } else {
            id = null;
        }
        return id instanceof String || id instanceof Number ? id.toString() : null;
    }

    private static Object getSuccessfulResult(final Object r) {
        if (r instanceof AsyncResult) {
            return ((AsyncResult<?>) r).result();
        }
        if (r instanceof Either && ((Either<?, ?>) r).isRight()) {
            return ((Either<?, ?>) r).right().getValue();
        }
        return null;
    }

    private static JsonObject createResourceAttributes(final String resourceType, final String resourceId) {
        final JsonObject attributes = new JsonObject().put(RESOURCE_TYPE_ATTRIBUTE, resourceType);
        if (Utils.isNotEmpty(resourceId)) {
            attributes.put(RESOURCE_ID_ATTRIBUTE, resourceId);
        }
        return attributes;
    }

    public EventStore getStore() {
        return store;
    }
}
