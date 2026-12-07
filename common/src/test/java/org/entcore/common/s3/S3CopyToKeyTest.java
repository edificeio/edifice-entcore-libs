package org.entcore.common.s3;

import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import org.entcore.common.storage.impl.S3Storage;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.nio.file.Files;
import java.util.UUID;

/**
 * Server-side copies against a real S3 API (LocalStack): {@code copyFileToKey} must store the copy under the
 * exact key it is given, while {@code copyFile} keeps generating a hashed key.
 */
@RunWith(VertxUnitRunner.class)
public class S3CopyToKeyTest {

	private static final String BUCKET = "storage";
	private static final int S3_PORT = 4566;

	@ClassRule
	public static final GenericContainer<?> localstack = new GenericContainer<>(DockerImageName.parse("localstack/localstack:4.12"))
			.withEnv("SERVICES", "s3")
			.withExposedPorts(S3_PORT)
			.waitingFor(Wait.forLogMessage(".*Ready\\.\\n", 1));

	private static Vertx vertx;
	private static S3Storage storage;
	private static S3Storage flatStorage;
	/** Reads objects back by their raw key, which {@link S3Storage} never exposes. */
	private static S3Client rawClient;

	@BeforeClass
	public static void beforeAll() throws Exception {
		localstack.execInContainer("awslocal", "s3", "mb", "s3://" + BUCKET);
		vertx = Vertx.vertx();
		final URI uri = new URI("http://" + localstack.getHost() + ":" + localstack.getMappedPort(S3_PORT));
		storage = new S3Storage(vertx, uri, "test", "test", "us-east-1", BUCKET, "", false, 10000, 100, 10000L, 4);
		flatStorage = new S3Storage(vertx, uri, "test", "test", "us-east-1", BUCKET, "", false, 10000, 100, 10000L, 4, true);
		rawClient = new S3Client(vertx, uri, "test", "test", "us-east-1", BUCKET, "");
	}

	@AfterClass
	public static void afterAll() {
		vertx.close();
	}

	@Test
	public void copyFileToKeyStoresTheCopyUnderTheExactKey(TestContext context) {
		final Async async = context.async();
		final String id = UUID.randomUUID().toString();
		final String destinationKey = "moderation/report-1/" + id;
		storage.writeBuffer(id, Buffer.buffer("attachment content"), "text/plain", "a.txt", written -> {
			context.assertEquals("ok", written.getString("status"), written.encode());
			storage.copyFileToKey(id, destinationKey, copied -> {
				context.assertEquals(new JsonObject().put("status", "ok").put("_id", destinationKey), copied);
				readRawKey(context, destinationKey, copy -> {
					context.assertEquals("attachment content", copy);
					readRawKey(context, S3Client.getPath(id), source -> {
						context.assertEquals("attachment content", source, "the source must be left untouched");
						async.complete();
					});
				});
			});
		});
	}

	/** Non-regression of the refactoring: the historical copy still lands under a fresh hashed key. */
	@Test
	public void copyFileStillCopiesUnderAHashedKey(TestContext context) {
		final Async async = context.async();
		final String id = UUID.randomUUID().toString();
		storage.writeBuffer(id, Buffer.buffer("workspace content"), "text/plain", "w.txt", written -> {
			context.assertEquals("ok", written.getString("status"), written.encode());
			storage.copyFile(id, copied -> {
				context.assertEquals("ok", copied.getString("status"), copied.encode());
				final String newId = copied.getString("_id");
				context.assertNotEquals(id, newId);
				readRawKey(context, S3Client.getPath(newId), copy -> {
					context.assertEquals("workspace content", copy);
					async.complete();
				});
			});
		});
	}

	/** A file of the message body may have been deleted from the workspace since the message was sent. */
	@Test
	public void copyFileToKeyFailsWhenTheSourceIsMissing(TestContext context) {
		final Async async = context.async();
		storage.copyFileToKey(UUID.randomUUID().toString(), "moderation/report-2/missing", copied -> {
			context.assertEquals("error", copied.getString("status"));
			async.complete();
		});
	}

	@Test
	public void copyFileToKeyRejectsAnUnsafeKey(TestContext context) {
		final String id = UUID.randomUUID().toString();
		final String[] invalidKeys = {null, " ", "/moderation/report-3/" + id, "moderation/../" + id, "moderation/a b/" + id};
		final Async async = context.async(invalidKeys.length);
		for (String invalidKey : invalidKeys) {
			storage.copyFileToKey(id, invalidKey, copied -> {
				context.assertEquals("error", copied.getString("status"));
				async.countDown();
			});
		}
	}

	/** In flat mode the source key is the id itself, not a hashed path. */
	@Test
	public void copyFileToKeyReadsTheFlatSourceKey(TestContext context) {
		final Async async = context.async();
		final String id = UUID.randomUUID().toString();
		final String destinationKey = "moderation/report-4/" + id;
		flatStorage.writeBuffer(id, Buffer.buffer("flat content"), "text/plain", "f.txt", written -> {
			context.assertEquals("ok", written.getString("status"), written.encode());
			flatStorage.copyFileToKey(id, destinationKey, copied -> {
				context.assertEquals("ok", copied.getString("status"), copied.encode());
				readRawKey(context, destinationKey, copy -> {
					context.assertEquals("flat content", copy);
					async.complete();
				});
			});
		});
	}

	/** Same for the historical copy, which used to look the source up under a hashed path whatever the mode. */
	@Test
	public void copyFileReadsTheFlatSourceKey(TestContext context) {
		final Async async = context.async();
		final String id = UUID.randomUUID().toString();
		flatStorage.writeBuffer(id, Buffer.buffer("flat content"), "text/plain", "f.txt", written -> {
			context.assertEquals("ok", written.getString("status"), written.encode());
			flatStorage.copyFile(id, copied -> {
				context.assertEquals("ok", copied.getString("status"), copied.encode());
				readRawKey(context, copied.getString("_id"), copy -> {
					context.assertEquals("flat content", copy);
					async.complete();
				});
			});
		});
	}

	private static void readRawKey(TestContext context, String key, io.vertx.core.Handler<String> handler) {
		try {
			final String destination = Files.createTempDirectory("s3-copy-test").resolve("object").toString();
			rawClient.writeToFileSystemWithId(key, destination, ar -> {
				context.assertTrue(ar.succeeded(), "no object under key " + key);
				handler.handle(vertx.fileSystem().readFileBlocking(destination).toString());
			});
		} catch (Exception e) {
			context.fail(e);
		}
	}

}
