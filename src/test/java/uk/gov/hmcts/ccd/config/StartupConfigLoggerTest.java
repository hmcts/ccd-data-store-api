package uk.gov.hmcts.ccd.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;

class StartupConfigLoggerTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> listAppender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(StartupConfigLogger.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(listAppender);
        listAppender.stop();
    }

    @Test
    void shouldLogEachListedPropertyWithItsValueAtInfo() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("spring.jpa.open-in-view", "false")
            .withProperty("some.secret", "hidden");

        new StartupConfigLogger(environment).logConfig();

        assertThat(listAppender.list.stream().map(ILoggingEvent::getLevel).toList(), contains(Level.INFO));
        assertThat(listAppender.list.stream().map(ILoggingEvent::getFormattedMessage).toList(),
            contains("spring.jpa.open-in-view=false"));
    }
}
