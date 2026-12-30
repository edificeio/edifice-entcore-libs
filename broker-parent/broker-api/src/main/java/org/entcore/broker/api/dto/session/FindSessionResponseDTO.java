

package org.entcore.broker.api.dto.session;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
/**
 * This class represents a response containing session information.
 * It includes the session details encapsulated in a SessionDto object.
 * The session object contains information about the session such as its ID, name, and associated actions.
 */
public class FindSessionResponseDTO {
  /**
   * The session object.
   * This contains the details of the session being requested.
   */
  private final SessionDto session;

  /**
   * Cookies to be set on the client.
   * These are returned when a session is created via query param token authentication.
   */
  private final List<String> cookies;

  /**
   * The application authenticated by HTTP Basic, which has no session.
   * Null when a user is authenticated. The caller must check that its scopes allow the request.
   */
  private final ClientDto client;

  @JsonCreator
  public FindSessionResponseDTO(@JsonProperty("session") SessionDto session,
                                @JsonProperty("cookies") List<String> cookies,
                                @JsonProperty("client") ClientDto client) {
    this.session = session;
    this.cookies = cookies;
    this.client = client;
  }

  /**
   * Constructor for the session of a user.
   * @param session the session object
   * @param cookies the cookies to be set on the client
   */
  public FindSessionResponseDTO(SessionDto session, List<String> cookies) {
    this(session, cookies, null);
  }

  /**
   * Constructor for backward compatibility when no cookies are provided.
   * @param session the session object
   */
  public FindSessionResponseDTO(SessionDto session) {
    this(session, null, null);
  }

  /**
   * Gets the session object.
   *
   * @return The session object containing details of the session.
   */
  public SessionDto getSession() { return session; }

  /**
   * Gets the cookies to be set on the client.
   *
   * @return The list of cookie header values, or null if no cookies were set.
   */
  public List<String> getCookies() { return cookies; }

  /**
   * Gets the application authenticated by HTTP Basic. Left out of the JSON when null, so that the
   * response sent for a user is unchanged.
   *
   * @return The application, or null when a user is authenticated.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public ClientDto getClient() { return client; }
}
