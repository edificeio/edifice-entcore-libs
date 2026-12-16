package org.entcore.broker.client;

import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.eventbus.ReplyFailure;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Only a failure sent back by the listener is considered already logged; timeouts, missing handlers and other errors
 * must still be logged as errors by the NATS bridge.
 */
public class ListenerFailureLogTest {

    @Test
    public void recipientFailureIsReportedByTheListener() {
        assertTrue(AbstractNATSBrokerClient.isFailureReportedByListener(
            new ReplyException(ReplyFailure.RECIPIENT_FAILURE, 500, "authentication.failed")));
    }

    @Test
    public void timeoutIsNotReportedByTheListener() {
        assertFalse(AbstractNATSBrokerClient.isFailureReportedByListener(
            new ReplyException(ReplyFailure.TIMEOUT, "timeout")));
    }

    @Test
    public void noHandlersIsNotReportedByTheListener() {
        assertFalse(AbstractNATSBrokerClient.isFailureReportedByListener(
            new ReplyException(ReplyFailure.NO_HANDLERS, "no handlers")));
    }

    @Test
    public void otherExceptionIsNotReportedByTheListener() {
        assertFalse(AbstractNATSBrokerClient.isFailureReportedByListener(new IllegalStateException("boom")));
    }
}
