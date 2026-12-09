/* Copyright © "Open Digital Education", 2014
 *
 * This program is published by "Open Digital Education".
 * You must indicate the name of the software and the company in any production /contribution
 * using the software and indicate on the home page of the software industry in question,
 * "powered by Open Digital Education" with a reference to the website: https://opendigitaleducation.com/.
 *
 * This program is free software, licensed under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, version 3 of the License.
 *
 * You can redistribute this application and/or modify it since you respect the terms of the GNU Affero General Public License.
 * If you modify the source code and then use this modified source code in your creation, you must make available the source code of your modifications.
 *
 * You should have received a copy of the GNU Affero General Public License along with the software.
 * If not, please see : <http://www.gnu.org/licenses/>. Full compliance requires reading the terms of this license and following its directives.

 *
 */

package org.entcore.common.notification;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import fr.wseduc.webutils.Utils;
import fr.wseduc.webutils.data.FileResolver;
import fr.wseduc.webutils.http.Renders;

import io.vertx.core.*;
import io.vertx.core.shareddata.LocalMap;
import io.vertx.core.shareddata.AsyncMap;
import org.entcore.common.http.request.JsonHttpServerRequest;
import org.entcore.common.user.UserInfos;
import org.entcore.common.utils.DateUtils;
import org.entcore.common.utils.StringUtils;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.eventbus.EventBus;
import io.vertx.core.eventbus.Message;
import io.vertx.core.file.FileProps;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.DecodeException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.core.logging.Logger;
import io.vertx.core.logging.LoggerFactory;


import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static fr.wseduc.webutils.Utils.handlerToAsyncHandler;

public class TimelineHelper {

	private static final int MAX_RETRY = 10;
	private static final JsonFactory JSON_FACTORY = new JsonFactory();
	private static final String TIMELINE_ADDRESS = "wse.timeline";
	private final static String messagesDir = FileResolver.absolutePath("i18n/timeline");
	private final EventBus eb;
	private final Renders render;
	private final Vertx vertx;
	private final JsonObject config;
	private final TimelineNotificationsLoader notificationsLoader;
	private static final Logger log = LoggerFactory.getLogger(TimelineHelper.class);
	private static final AtomicBoolean i18nLoaded = new AtomicBoolean(false);

	public TimelineHelper(Vertx vertx, EventBus eb, JsonObject config) {
		this.eb = eb;
		this.render = new Renders(vertx, config);
		this.vertx = vertx;
		this.config = config;
		this.notificationsLoader = TimelineNotificationsLoader.getInstance(vertx);
		// I18n is loaded into a shared async map, so it only needs to be loaded once per
		// class loader regardless of the number of TimelineHelper instances created.
		if (i18nLoaded.compareAndSet(false, true)) {
			loadTimelineI18n();
			loadAssetsTimelineDirectory();
		}
	}

	public void notifyTimeline(HttpServerRequest request,  String notificationName,
			UserInfos sender, List<String> recipients, JsonObject params){
		notifyTimeline(request, notificationName, sender, recipients, null, null, params);
	}
	public void notifyTimeline(HttpServerRequest request,  String notificationName,
			UserInfos sender, List<String> recipients, String resource, JsonObject params){
		notifyTimeline(request, notificationName, sender, recipients, resource, null, params);
	}
	public void notifyTimeline(HttpServerRequest request, final String notificationName,
							   UserInfos sender, final List<String> recipients, String resource, String subResource, final JsonObject params) {
		notifyTimeline(request, notificationName, sender, recipients, resource, subResource, params, false);
	}
	public void notifyTimeline(final HttpServerRequest req, final String notificationName, UserInfos sender,
			final List<String> recipients, String resource, String subResource, final JsonObject params, final boolean disableAntiFlood){
		notifyTimeline(req, notificationName, sender, recipients, resource, subResource, params, disableAntiFlood, null);
	}
	public Future<JsonObject> notifyTimeline(final HttpServerRequest req, final String notificationName,
											 UserInfos sender, final List<String> recipients, String resource, String subResource, final JsonObject params, final boolean disableAntiFlood, JsonObject preview){
		final Promise<JsonObject> promise = Promise.promise();
    	notificationsLoader.getNotification(notificationName, notification -> {
			JsonArray r = new fr.wseduc.webutils.collections.JsonArray();
			for (String userId: recipients) {
				r.add(new JsonObject().put("userId", userId).put("unread", 1));
			}
			final JsonObject event = new JsonObject()
					.put("action", "add")
					.put("type", notification.getString("type"))
					.put("event-type", notification.getString("event-type"))
					.put("recipients", r)
					.put("recipientsIds", new fr.wseduc.webutils.collections.JsonArray(recipients));
			if (resource != null) {
				event.put("resource", resource);
			}
			if (sender != null) {
				event.put("sender", sender.getUserId());
			}
			if (subResource != null && !subResource.trim().isEmpty()) {
				event.put("sub-resource", subResource);
			}
			if (disableAntiFlood || params.getBoolean("disableAntiFlood", false)) {
				event.put("disableAntiFlood", true);
				if (params.containsKey("disableAntiFlood")) {
					params.remove("disableAntiFlood");
				}
			}
			if (preview != null) {
				event.put("preview", preview);
			}
			Long date = params.getLong("timeline-publish-date");
			if (date != null) {
				event.put("date", new JsonObject().put("$date", DateUtils.formatUtcDateTime(date)));
				params.remove("timeline-publish-date");
			}

			event.put("pushNotif", params.remove("pushNotif"));
			if( params.getString("moderationUri") != null ) {
				event.put("moderationUri", params.remove("moderationUri"));
			}
			event.put("disableMailNotification", params.remove("disableMailNotification"));

			HttpServerRequest request;
			if (req == null) {
				request = new JsonHttpServerRequest(new JsonObject());
			} else {
				request = req;
			}
			event.put("params", params)
				.put("notificationName", notificationName)
				.put("notification", notification)
				.put("request", new JsonObject().put("headers",
						new JsonObject()
								.put("Host", Renders.getHost(request))
								.put("X-Forwarded-Proto", Renders.getScheme(request))
								.put("Accept-Language", request.headers().get("Accept-Language"))
				));
			eb.request(TIMELINE_ADDRESS, event, handlerToAsyncHandler(new Handler<Message<JsonObject>>() {
				public void handle(Message<JsonObject> event) {
					JsonObject result = event.body();
					if("error".equals(result.getString("status", "error"))){
						log.error("Error in timeline notification : " + result.getString("message"));
						promise.fail(result.getString("message"));
					} else {
						promise.complete(result);
					}
				}
			}));
		});
		return promise.future();
	}

	/**
	 * @deprecated
	 * Notification system was refactored in version 1.16.1
	 */
	@Deprecated
	public void notifyTimeline(HttpServerRequest request, UserInfos sender, String type, String eventType,
							   List<String> recipients, String resource, String template, JsonObject params) {
		notifyTimeline(request, sender, type, eventType, recipients, resource, null, template, params);
	}
	/**
	 * @deprecated
	 * Notification system was refactored in version 1.16.1
	 */
	@Deprecated
	public void notifyTimeline(HttpServerRequest request, UserInfos sender, String type, final String eventType,
			List<String> recipients, String resource, String subResource, String template, JsonObject params) {
		JsonArray r = new fr.wseduc.webutils.collections.JsonArray();
		for (String userId: recipients) {
			r.add(new JsonObject().put("userId", userId).put("unread", 1));
		}
		final JsonObject event = new JsonObject()
				.put("action", "add")
				.put("type", type)
				.put("event-type", eventType)
				.put("recipients", r);
		if (resource != null) {
			event.put("resource", resource);
		}
		if (sender != null) {
			event.put("sender", sender.getUserId());
		}
		if (subResource != null && !subResource.trim().isEmpty()) {
			event.put("sub-resource", subResource);
		}
		Long date = params.getLong("timeline-publish-date");
		if (date != null) {
			event.put("date", new JsonObject().put("$date", date));
			params.remove("timeline-publish-date");
		}
		render.processTemplate(request, template, params, new Handler<String>() {
			@Override
			public void handle(String message) {
				if (message != null) {
					event.put("message", message);
					eb.request(TIMELINE_ADDRESS, event);
				} else {
					log.error("Unable to send timeline " + eventType + " notification.");
				}
			}
		});
	}


	private void loadTimelineI18n() {
		vertx.fileSystem().exists(messagesDir, new Handler<AsyncResult<Boolean>>() {
			@Override
			public void handle(AsyncResult<Boolean> ar) {
				if (ar.succeeded() && ar.result()) {
					vertx.fileSystem().readDir(messagesDir, new Handler<AsyncResult<List<String>>>() {
						@Override
						public void handle(AsyncResult<List<String>> ar) {
							if (ar.succeeded()) {
								readI18nTimeline(ar);
							}
						}
					});
				} else {
					log.warn("I18n directory " + messagesDir + " doesn't exist.");
				}
			}
		});
	}

	private void readI18nTimeline(AsyncResult<List<String>> ar) {
		final Map<String, JsonObject> messages = new HashMap<>();
		final AtomicInteger count = new AtomicInteger(ar.result().size());
		for(final String path : ar.result()) {
			log.debug("... load i18n from " + path);
			vertx.fileSystem().props(path, new Handler<AsyncResult<FileProps>>() {
				@Override
				public void handle(AsyncResult<FileProps> ar) {
					if (ar.succeeded() && ar.result().isRegularFile()) {
						final String k = new File(path).getName().split("\\.")[0];
						vertx.fileSystem().readFile(path, new Handler<AsyncResult<Buffer>>() {
							@Override
							public void handle(AsyncResult<Buffer> ar) {
								if (ar.succeeded()) {
									JsonObject jo = new JsonObject(
											ar.result().toString("UTF-8"));
									messages.put(k, jo);
								}
								if (count.decrementAndGet() == 0) {
									appendTimelineEventsI18n(messages);
								}
							}
						});
					} else {
						log.info("... Unable to load i18n from " + path);
						if (count.decrementAndGet() == 0) {
							appendTimelineEventsI18n(messages);
						}
					}
				}
			});
		}
	}

	private void loadAssetsTimelineDirectory() {
		final String[] app = Utils.loadFromResource("mod.json").getString("main").split("\\.");
		final String assetsDirectory = config.getString("assets-path", "../..") + File.separator + "assets";
		final String i18nDirectory = assetsDirectory + File.separator + "i18n" + File.separator + app[app.length - 1] +
				File.separator + "timeline";
		final String i18nDirectory2 = assetsDirectory + File.separator + "i18n" + File.separator + "Timeline";
		loadAssetsTimelineDirectory(i18nDirectory);
		loadAssetsTimelineDirectory(i18nDirectory2);
	}

	private void loadAssetsTimelineDirectory(String i18nDirectory) {
		vertx.fileSystem().exists(i18nDirectory, new Handler<AsyncResult<Boolean>>() {
			@Override
			public void handle(AsyncResult<Boolean> ar) {
				if (ar.succeeded() && ar.result()) {
					vertx.fileSystem().readDir(i18nDirectory, new Handler<AsyncResult<List<String>>>() {
						@Override
						public void handle(AsyncResult<List<String>> asyncResult) {
							if (asyncResult.succeeded()) {
								readI18nTimeline(asyncResult);
							} else {
								log.error("Error loading assets i18n timeline.", asyncResult.cause());
							}
						}
					});
				} else if (ar.failed()) {
					log.error("Error loading assets i18n timeline.", ar.cause());
				}
			}
		});
	}

	private void appendTimelineEventsI18n(Map<String, JsonObject> i18ns) {
		vertx.sharedData().<String, String>getAsyncMap("timelineEventsI18n")
				.onSuccess(eventsI18n -> mergeTimelineEventsI18n(eventsI18n, i18ns));
	}

	/**
	 * Public static method to append timeline i18n entries to the shared map.
	 * Can be called from TimelineBrokerListenerImpl.
	 *
	 * @param vertx The Vertx instance
	 * @param i18ns Map of language codes to their translation JsonObjects
	 */
	public static Future<Void> appendTimelineEventsI18n(final Vertx vertx, final Map<String, JsonObject> i18ns) {
		final Promise<Void> promise = Promise.promise();
		vertx.sharedData().<String, String>getAsyncMap("timelineEventsI18n").onSuccess(eventsI18n -> {
			mergeTimelineEventsI18n(eventsI18n, i18ns);
			promise.complete();
		}).onFailure(promise::fail);
		return promise.future();
	}

	private static void mergeTimelineEventsI18n(AsyncMap<String, String> eventsI18n, Map<String, JsonObject> i18ns) {
		for (Map.Entry<String, JsonObject> e : i18ns.entrySet()) {
			final JsonObject fragment = e.getValue();
			if (fragment == null || fragment.isEmpty()) continue;
			mergeEventsI18n(eventsI18n, e.getKey(), fragment, 0);
		}
	}

	/**
	 * Merges a module's i18n fragment into the shared per-locale entry by translation key,
	 * instead of concatenating raw JSON strings.
	 */
	private static void mergeEventsI18n(AsyncMap<String, String> eventsI18n, String key, JsonObject fragment, int retry) {
		if (retry > MAX_RETRY) {
			log.warn("Merge eventsI18n not updated after max retries : " + retry);
			return;
		}
		eventsI18n.get(key).onSuccess(old -> {
			final JsonObject existing = parseEventsI18n(old);
			final JsonObject merged = existing.copy().mergeIn(fragment);
			if (merged.equals(existing)) {
				return;
			}
			final String encoded = merged.encode();
			if (old == null) {
				eventsI18n.putIfAbsent(key, encoded)
						.onSuccess(previous -> {
							if (previous != null) {
								mergeEventsI18n(eventsI18n, key, fragment, retry + 1);
							}
						})
						.onFailure(ex -> log.error("Error when put eventsI18n on key " + key, ex));
			} else {
				eventsI18n.replaceIfPresent(key, old, encoded)
						.onSuccess(updated -> {
							if (!updated) {
								mergeEventsI18n(eventsI18n, key, fragment, retry + 1);
							}
						})
						.onFailure(ex -> log.error("Error when update eventsI18n on key " + key, ex));
			}
		}).onFailure(ex -> log.error("Error when read eventsI18n on key " + key, ex));
	}


	/**
	 * Parses the shared map's stored value for one locale. Understands the current format (a
	 * valid standalone JSON object), the legacy format written before the merge logic above
	 * shipped (a headless fragment with a trailing comma, missing braces), and the mix of both
	 * that a module still running the legacy code produces by appending its fragment to a
	 * current value ({@code {"a":"A"}"k":"K",}). The mixed value is salvaged rather than
	 * discarded, so the next merge rewrites it whole instead of keeping a single module's keys.
	 */
	public static JsonObject parseEventsI18n(String raw) {
		if (StringUtils.isEmpty(raw)) {
			return new JsonObject();
		}
		try {
			return new JsonObject(raw);
		} catch (DecodeException e) {
			// not the current format, see below
		}
		if (raw.startsWith("{")) {
			return parseMixedEventsI18n(raw);
		}
		try {
			return parseLegacyEventsI18n(raw);
		} catch (DecodeException e) {
			log.error("Bad legacy eventsI18n value, discarding: " + raw, e);
			return new JsonObject();
		}
	}

	/**
	 * A current-format object followed by legacy fragments. The fragments were appended after
	 * the object, so their keys win, as they did with the legacy concatenation. The object's end
	 * is found with a streaming parser because values hold mustache braces ({@code {{username}}}).
	 */
	private static JsonObject parseMixedEventsI18n(String raw) {
		final JsonObject head;
		final String tail;
		try (JsonParser parser = JSON_FACTORY.createParser(raw)) {
			parser.nextToken();
			parser.skipChildren();
			final int end = (int) parser.currentLocation().getCharOffset();
			head = new JsonObject(raw.substring(0, end));
			tail = raw.substring(end).trim();
		} catch (IOException | DecodeException e) {
			log.error("Bad eventsI18n value, discarding: " + raw, e);
			return new JsonObject();
		}
		if (tail.isEmpty()) {
			return head;
		}
		try {
			final JsonObject legacy = parseLegacyEventsI18n(tail);
			// only a module still running a legacy common appends after a current-format value;
			// the keys are the only trace of which one it is
			log.warn("eventsI18n value appended by a module still on a legacy common version, appended keys: "
					+ legacy.fieldNames());
			return head.mergeIn(legacy);
		} catch (DecodeException e) {
			log.warn("Unreadable legacy tail in eventsI18n value, keeping its leading object only: " + tail, e);
			return head;
		}
	}

	private static JsonObject parseLegacyEventsI18n(String fragment) {
		final String body = fragment.endsWith(",") ? fragment.substring(0, fragment.length() - 1) : fragment;
		return new JsonObject("{" + body + "}");
	}

}
