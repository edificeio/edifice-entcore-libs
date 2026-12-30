package org.entcore.session;

import fr.wseduc.webutils.request.filter.UserAuthFilter;
import fr.wseduc.webutils.security.SecureHttpServerRequest;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import io.vertx.core.logging.Logger;
import io.vertx.core.logging.LoggerFactory;
import io.vertx.core.shareddata.LocalMap;
import io.edifice.session.events.SessionBrokerListener;
import io.edifice.session.v1.*;
import org.entcore.common.events.EventStore;
import org.entcore.common.events.EventStoreFactory;
import org.entcore.common.http.BasicFilter;
import org.entcore.common.http.QueryParamTokenFilter;
import org.entcore.common.http.UserAuthWithQueryParamFilter;
import org.entcore.common.http.filter.AppOAuthResourceProvider;
import org.entcore.common.http.request.JsonHttpServerRequest;
import org.entcore.common.session.SessionRecreationRequest;
import org.entcore.common.http.response.JsonHttpResponse;
import org.entcore.common.user.UserInfos;
import org.entcore.common.user.UserUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.vertx.core.http.HttpServerResponse;

import static org.entcore.session.util.SessionRequests.describe;
import static org.entcore.session.util.SessionRequests.isValid;

/**
 * Implements the SessionService contract of edifice-events-definition.
 * This class handles session management operations received through the message broker.
 * It uses AuthManager directly and utility methods from UserUtils.
 */
public class SessionBrokerListenerImpl extends SessionBrokerListener {
    
    private static final Logger log = LoggerFactory.getLogger(SessionBrokerListenerImpl.class);
    private final AuthManager authManager;
    private final LocalMap<Object, Object> serverConfig;
    private final Map<String, EventStore> eventStoreCache = new HashMap<>();
    /**
     * Constructor for SessionBrokerListenerImpl with AuthManager dependency.
     *
     * @param authManager The AuthManager instance for session operations
     */
    public SessionBrokerListenerImpl(AuthManager authManager) {
        super(authManager.getVertx());
        this.authManager = authManager;
        final Vertx vertx = authManager.getVertx();
        this.serverConfig = authManager.getVertx().sharedData().getLocalMap("server");
        // Do not initialize it here because it was already initialized in AuthManager
        //CookieHelper.getInstance().init((String) serverConfig.get("signKey"),
        //        (String) serverConfig.get("sameSiteValue"),
        //        io.vertx.core.logging.LoggerFactory.getLogger(getClass()));
        // init needed by OAuthResourceProvider
        EventStoreFactory.getFactory().setVertx(vertx);
    }
    
    /**
     * Finds a session using multiple authentication methods through UserAuthWithQueryParamFilter:
     * - Direct sessionId
     * - JWT token (from headers or query params)
     * - OAuth Bearer token
     * - Cookie-based session
     * 
     * @param request The request containing authentication information
     * @return A Future containing the session response or an error
     */
    @Override
    protected Future<FindSessionResponse> onFindSession(FindSessionRequest request) {
        // Validate the request
        if (!isValid(request)) {
            log.error("Invalid findSession request: request is null or invalid {}", describe(request));
            return Future.failedFuture("request.parameters.invalid");
        }
        
        // Direct sessionId check first (highest priority)
        if (request.getSessionId() != null && !request.getSessionId().isEmpty()) {
            return getSessionById(request.getSessionId());
        }
        
        // Create a request that can be used with the filter
        final SecureHttpServerRequest secureRequest = createSecureRequest(request);
        
        // Use UserAuthWithQueryParamFilter to get session
        return getSessionWithFilter(secureRequest, request.getPathPrefix());
    }

    /**
     * Creates a SecureHttpServerRequest from the FindSessionRequest
     * This encapsulates all HTTP request simulation logic
     * 
     * @param request The FindSessionRequest with authentication data
     * @return A SecureHttpServerRequest that can be used with filters
     */
    private SecureHttpServerRequest createSecureRequest(FindSessionRequest request) {
        final JsonObject jsonRequest = new JsonObject();
        final MultiMap headers = MultiMap.caseInsensitiveMultiMap();
        
        // Add cookies if available
        if (request.getCookies() != null && !request.getCookies().isEmpty()) {
            headers.add("Cookie", request.getCookies());
        }
        
        // Add any other headers from the request (Authorization, etc.)
        if (request.getHeaders() != null && !request.getHeaders().isEmpty()) {
            for (Map.Entry<String, String> header : request.getHeaders().entrySet()) {
                headers.add(header.getKey(), header.getValue());
            }
        }
        
        // Add query parameters
        if (request.getParams() != null && !request.getParams().isEmpty()) {
            JsonObject params = new JsonObject();
            for (Map.Entry<String, String> param : request.getParams().entrySet()) {
                params.put(param.getKey(), param.getValue());
            }
            jsonRequest.put("params", params);
        }
        jsonRequest.put("path", request.getPath());
        return new SecureHttpServerRequest(new JsonHttpServerRequest(jsonRequest, headers));
    }

    /**
     * Gets a session using UserAuthWithQueryParamFilter for authentication
     * This handles OAuth, JWT and cookie authentication
     * 
     * @param secureRequest The SecureHttpServerRequest with auth data
     * @param pathPrefix The path prefix for OAuth scope verification
     * @return A Future with the session response or error
     */
    private Future<FindSessionResponse> getSessionWithFilter(SecureHttpServerRequest secureRequest, String pathPrefix) {
        // Initialize the filter with all required components
        final Optional<Object> oauthCache = Optional.ofNullable(serverConfig.get("oauthCache"));
        final Optional<JsonObject> oauthConfigJson = oauthCache.map(e-> new JsonObject((String)e));
        final Optional<Integer> oauthTtl = oauthConfigJson.map(e -> e.getInteger("ttlSeconds"));
        // Create the filter with the path prefix and OAuth TTL
        // Note: oauthTtl is optional, if not present, it will be set to default value in AppOAuthResourceProvider
        final String module = AppOAuthResourceProvider.moduleFromPrefix(pathPrefix);
        final EventStore eventStore = eventStoreCache.computeIfAbsent(
            module, m -> EventStoreFactory.getFactory().getEventStore(m));
        final UserAuthFilter userAuth = new UserAuthWithQueryParamFilter(
            new AppOAuthResourceProvider(
                authManager.getVertx().eventBus(),
                pathPrefix,
                eventStore,
                // we dont need to cache "oauth sessions"
                Optional::empty,
                oauthTtl
            ),
            new BasicFilter(),
            new QueryParamTokenFilter(),
            authManager.getVertx(),
            authManager.config()
        );
        
        final Promise<FindSessionResponse> promise = Promise.promise();
        
        // Use the filter to check if the request can access
        userAuth.canAccess(secureRequest, canAccess -> {
            if (Boolean.TRUE.equals(canAccess)) {
                // Authentication successful, get the session
                UserUtils.getUserInfos(authManager.getVertx().eventBus(), secureRequest, userInfos -> {
                    if (userInfos != null) {
                        final String sessionId = UserUtils.getSessionId(secureRequest).orElse(null);
                        final Session session = fromUserInfos(userInfos, sessionId);

                        // Extract cookies from the response if it's a JsonHttpResponse
                        final List<String> cookies = extractCookies(secureRequest);

                        promise.complete(new FindSessionResponse(session, cookies));
                    } else {
                        log.warn("Failed to convert session data to UserInfos");
                        promise.fail("session.conversion.error");
                    }
                });
            } else {
                log.debug("Authentication failed with all methods");
                promise.fail("authentication.failed");
            }
        });
        
        return promise.future();
    }

    /**
     * Extracts cookies from the HTTP response if it's a JsonHttpResponse.
     * This allows the NestJS middleware to set cookies on the client.
     *
     * @param secureRequest the secure HTTP request
     * @return list of Set-Cookie header values, or null if not available
     */
    private List<String> extractCookies(final SecureHttpServerRequest secureRequest) {
        try {
            // SecureHttpServerRequest.response() returns the wrapped request's response
            // But we need to access the JsonHttpServerRequest's getResponse() to get JsonHttpResponse
            final HttpServerResponse response = secureRequest.response();
            if (response instanceof JsonHttpResponse) {
                final JsonHttpResponse jsonResponse = (JsonHttpResponse) response;
                final MultiMap headers = jsonResponse.getHeaders();
                if (headers != null) {
                    return headers.getAll("Set-Cookie");
                }
            }
        } catch (Exception e) {
            log.warn("Failed to extract cookies from response: {}", e.getMessage());
        }
        return null;
    }

    /**
     * Gets a session directly by its ID
     */
    private Future<FindSessionResponse> getSessionById(String sessionId) {
        log.debug("Getting session with direct sessionId: {}", sessionId);
        final Promise<FindSessionResponse> promise = Promise.promise();
        
        authManager.findBySessionId(sessionId).onComplete(ar -> {
            if (ar.succeeded() && ar.result() != null) {
                try {
                    final UserInfos userInfos = UserUtils.sessionToUserInfos(ar.result());
                    if (userInfos != null) {
                        final Session session = fromUserInfos(userInfos, sessionId);
                        promise.complete(new FindSessionResponse(session, null));
                    } else {
                        promise.fail("invalid.session.data");
                    }
                } catch (Exception e) {
                    log.error("Error processing session data from sessionId", e);
                    promise.fail(e);
                }
            } else {
                promise.fail("session.not.found");
            }
        });
        
        return promise.future();
    }

    /**
     * Creates a new Session instance from a UserInfos object.
     * This method converts the user information from the common model to the DTO of the SessionService contract.
     *
     * @param userInfos The UserInfos object containing user data
     * @return A new Session instance with data from the UserInfos object, or null if input is null
     */
    private Session fromUserInfos(final UserInfos userInfos, final String sessionId) {
        if (userInfos == null) {
            return null;
        }

        // Convert authorized actions if present
        // (the builder names each field: the positional constructor makes it easy to swap type, name and displayName)
        final List<SessionAction> actionDtos = new ArrayList<>();
        if (userInfos.getAuthorizedActions() != null) {
            for (Object actionObj : userInfos.getAuthorizedActions()) {
                if (actionObj instanceof UserInfos.Action) {
                    final UserInfos.Action action = (UserInfos.Action) actionObj;
                    actionDtos.add(new SessionActionBuilder()
                            .withType(action.getType())
                            .withName(action.getName())
                            .withDisplayName(action.getDisplayName())
                            .build());
                } else if (actionObj instanceof JsonObject) {
                    final JsonObject action = (JsonObject) actionObj;
                    actionDtos.add(new SessionActionBuilder()
                            .withType(action.getString("type"))
                            .withName(action.getString("name"))
                            .withDisplayName(action.getString("displayName"))
                            .build());
                }
            }
        }

        // Convert classes - optimized version using a single loop
        final List<SessionClass> classDtos = new ArrayList<>();
        if (userInfos.getClasses() != null) {
            final List<String> classNames = userInfos.getRealClassNames(); // May be null
            for (int i = 0; i < userInfos.getClasses().size(); i++) {
                final String classId = userInfos.getClasses().get(i);
                String className = null;
                
                // Use the className if available for this index
                if (classNames != null && i < classNames.size()) {
                    className = classNames.get(i);
                }
                
                classDtos.add(new SessionClass(classId, className));
            }
        }

        // Convert groups
        final List<SessionGroup> groupDtos = new ArrayList<>();
        if (userInfos.getGroupsIds() != null) {
            for (String groupId : userInfos.getGroupsIds()) {
                groupDtos.add(new SessionGroup(groupId, null));
            }
        }

        // Convert structures - using the same optimization pattern
        final List<SessionStructure> structureDtos = new ArrayList<>();
        if (userInfos.getStructures() != null) {
            final List<String> structureNames = userInfos.getStructureNames(); // May be null
            for (int i = 0; i < userInfos.getStructures().size(); i++) {
                final String structureId = userInfos.getStructures().get(i);
                String structureName = null;
                
                // Use the structureName if available for this index
                if (structureNames != null && i < structureNames.size()) {
                    structureName = structureNames.get(i);
                }
                
                structureDtos.add(new SessionStructure(structureId, structureName));
            }
        }

        // Convert functions
        final List<SessionUserFunction> functionDtos = new ArrayList<>();
        if (userInfos.getFunctions() != null) {
            for (Map.Entry<String, UserInfos.Function> entry : userInfos.getFunctions().entrySet()) {
                UserInfos.Function function = entry.getValue();
                functionDtos.add(new SessionUserFunction(
                    function.getScope(),
                    function.getCode()
                ));
            }
        }

        // Determine if user is a super admin using UserUtils
        boolean isSuperAdmin = UserUtils.isSuperAdmin(userInfos);

        // Create and return the Session
        return new SessionBuilder()
                .withSessionId(sessionId)
                .withUserId(userInfos.getUserId())
                .withExternalId(userInfos.getExternalId())
                .withFirstName(userInfos.getFirstName())
                .withLastName(userInfos.getLastName())
                .withUsername(userInfos.getUsername())
                .withBirthDate(userInfos.getBirthDate())
                .withLevel(userInfos.getLevel())
                .withType(userInfos.getType())
                .withLogin(userInfos.getLogin())
                .withEmail(userInfos.getEmail())
                .withMobile(userInfos.getMobile())
                .withAuthorizedActions(actionDtos)
                .withClasses(classDtos)
                .withGroups(groupDtos)
                .withStructures(structureDtos)
                .withFunctions(functionDtos)
                .withSuperAdmin(isSuperAdmin)
                .build();
    }

    /**
     * Refreshes a session by calling AuthManager with the action 'recreate'.
     * This method is used to refresh session data and extend the session lifetime.
     *
     * @param request The request containing sessionId and userId for the session to be refreshed
     * @return A Future containing the response of the refresh operation
     */
    @Override
    protected Future<RefreshSessionResponse> onRefreshSession(RefreshSessionRequest request) {
        if (!isValid(request)) {
            return Future.failedFuture("request.parameters.invalid");
        }
        // Build the SessionRecreationRequest
        final SessionRecreationRequest recreationRequest =
            new SessionRecreationRequest(
                request.getUserId(),
                request.getSessionId(),
                request.isRefreshOnly()
            );
        return authManager.recreateSession(recreationRequest)
            .map(session -> new RefreshSessionResponse(session.getString("_id")));
    }

    /**
     * Refreshes every active session of a given user by calling AuthManager, without needing to know any of
     * their sessionId in advance.
     *
     * @param request The request containing the userId whose sessions should be refreshed
     * @return A Future containing the ids of the refreshed sessions
     */
    @Override
    protected Future<RefreshAllSessionsResponse> onRefreshAllSessions(RefreshAllSessionsRequest request) {
        if (!isValid(request)) {
            return Future.failedFuture("request.parameters.invalid");
        }
        return authManager.refreshAllSessions(request.getUserId())
            .map(RefreshAllSessionsResponse::new);
    }
}