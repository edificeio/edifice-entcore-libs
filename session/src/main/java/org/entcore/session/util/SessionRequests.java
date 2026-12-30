package org.entcore.session.util;

import io.edifice.session.v1.FindSessionRequest;
import io.edifice.session.v1.RefreshAllSessionsRequest;
import io.edifice.session.v1.RefreshSessionRequest;
import org.apache.commons.lang3.StringUtils;

import java.util.Map;

/**
 * Validation and description of the requests of the SessionService contract, whose generated DTOs have neither.
 * The rules are the ones of the former broker-api DTOs.
 */
public final class SessionRequests {

    private SessionRequests() {
    }

    /** A session id, cookies, headers or params are required to find the session. */
    public static boolean isValid(FindSessionRequest request) {
        return request != null && (StringUtils.isNotBlank(request.getSessionId())
                || StringUtils.isNotBlank(request.getCookies())
                || isNotEmpty(request.getHeaders())
                || isNotEmpty(request.getParams()));
    }

    /** The user and the session are required. */
    public static boolean isValid(RefreshSessionRequest request) {
        return request != null && StringUtils.isNotEmpty(request.getUserId()) && StringUtils.isNotEmpty(request.getSessionId());
    }

    /** The user is required. */
    public static boolean isValid(RefreshAllSessionsRequest request) {
        return request != null && StringUtils.isNotEmpty(request.getUserId());
    }

    /**
     * Describes a request for the logs, without the secrets it carries (session id, cookies, values of the headers and
     * params, that may hold tokens).
     */
    public static String describe(FindSessionRequest request) {
        if (request == null) {
            return "null";
        }
        return "FindSessionRequest{" +
                "sessionId='" + (request.getSessionId() != null ? "***" : "null") + '\'' +
                ", cookieProvided=" + StringUtils.isNotBlank(request.getCookies()) +
                ", headersCount=" + size(request.getHeaders()) +
                ", paramsCount=" + size(request.getParams()) +
                ", pathPrefix='" + request.getPathPrefix() + '\'' +
                ", path='" + request.getPath() + '\'' +
                '}';
    }

    private static boolean isNotEmpty(Map<?, ?> map) {
        return map != null && !map.isEmpty();
    }

    private static int size(Map<?, ?> map) {
        return map == null ? 0 : map.size();
    }
}
