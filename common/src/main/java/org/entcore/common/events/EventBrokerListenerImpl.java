package org.entcore.common.events;

import fr.wseduc.webutils.security.SecureHttpServerRequest;
import io.edifice.event.events.EventBrokerListener;
import io.edifice.event.v1.CreateEventRequest;
import io.edifice.event.v1.CreateEventResponse;
import io.edifice.event.v1.CreateEventResponseBuilder;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import org.apache.commons.lang3.StringUtils;
import org.entcore.common.http.request.JsonHttpServerRequest;
import io.vertx.core.logging.Logger;
import io.vertx.core.logging.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Implementation of EventBrokerListener to handle event storage via broker messaging system.
 * This class receives event storage requests, transforms them into appropriate format,
 * and delegates to the EventStore for actual storage.
 */
public class EventBrokerListenerImpl extends EventBrokerListener {

    private static final Logger log = LoggerFactory.getLogger(EventBrokerListenerImpl.class);
    private final Map<String, EventStore> eventStoreCache = new HashMap<>();

    public EventBrokerListenerImpl(final Vertx vertx) {
        super(vertx);
    }

    /**
     * Create and store an event based on the received request
     * 
     * @param request The request containing event details
     * @return Future with response indicating success/failure
     */
    @Override
    protected Future<CreateEventResponse> onCreateAndStoreEvent(CreateEventRequest request) {
        try {
            // Validate the request
            if (!isValid(request)) {
                log.error("Invalid request for createAndStoreEvent: " + describe(request));
                return Future.failedFuture(new IllegalArgumentException("request.parameters.invalid"));
            }
            
            final String eventType = request.getEventType();
            
            final EventStore eventStore = eventStoreCache.computeIfAbsent(
                request.getModule(), m -> EventStoreFactory.getFactory().getEventStore(m));
            
            // Always create a simulated HttpServerRequest with all available information
            SecureHttpServerRequest httpRequest = createSimulatedHttpRequest(request);

            final JsonObject customAttributes = toCustomAttributes(request);

            // Always use the same method to store the event
            eventStore.createAndStoreEvent(eventType, httpRequest, customAttributes);
            
            // Return success response
            return Future.succeededFuture(new CreateEventResponseBuilder().withEventId("").build());
        } catch (Exception e) {
            log.error("Error while creating and storing event", e);
            return Future.failedFuture("event.creation.error");
        }
    }

    static boolean isValid(CreateEventRequest request) {
        return request != null
                && StringUtils.isNotEmpty(request.getEventType())
                && StringUtils.isNotEmpty(request.getModule());
    }

    private static String describe(CreateEventRequest request) {
        if (request == null) {
            return "null";
        }
        return "{eventType=" + request.getEventType() + ", module=" + request.getModule() + ", path=" + request.getPath()
                + ", resourceType=" + request.getResourceType() + "}";
    }

    /**
     * Builds the custom attributes of the event from the request.
     *
     * @param request The request containing event details
     * @return the custom attributes of the event
     */
    static JsonObject toCustomAttributes(CreateEventRequest request) {
        final JsonObject customAttributes = new JsonObject();
        // Add resourceType only if it's not empty
        if (StringUtils.isNotEmpty(request.getResourceType())) {
            customAttributes.put("resource-type", request.getResourceType());
        }
        // Add origin only when provided
        if (StringUtils.isNotEmpty(request.getOriginModule())) {
            customAttributes.put(EventHelper.ORIGIN_MODULE, request.getOriginModule());
        }
        if (StringUtils.isNotEmpty(request.getOriginResourceId())) {
            customAttributes.put(EventHelper.ORIGIN_RESOURCE_ID, request.getOriginResourceId());
        }
        return customAttributes;
    }

    /**
     * Creates a simulated HttpServerRequest based on the received request data
     * 
     * @param request The data transfer object containing request information
     * @return A SecureHttpServerRequest constructed from the provided data
     */
    private SecureHttpServerRequest createSimulatedHttpRequest(CreateEventRequest request) {
        // Create base JSON structure for the request
        final JsonObject jsonRequest = new JsonObject();
        jsonRequest.put("path", request.getPath() != null ? request.getPath() : "/");
        
        // Set up headers
        final MultiMap headers = MultiMap.caseInsensitiveMultiMap();
        // force IP
        headers.add("X-Forwarded-For", request.getIp());
        // Add provided headers
        if (request.getHeaders() != null) {
            for (Map.Entry<String, String> header : request.getHeaders().entrySet()) {
                headers.add(header.getKey(), header.getValue());
            }
        }
        
        // Add specific headers if provided individually
        if (request.getUserAgent() != null) {
            headers.add("User-Agent", request.getUserAgent());
        }
        
        // Create and return the request
        return new SecureHttpServerRequest(new JsonHttpServerRequest(jsonRequest, headers));
    }
}