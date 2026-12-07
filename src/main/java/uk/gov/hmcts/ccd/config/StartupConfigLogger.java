package uk.gov.hmcts.ccd.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Slf4j
public class StartupConfigLogger {

    private static final List<String> LOGGED_PROPERTIES = List.of("spring.jpa.open-in-view");
    private final Environment environment;

    public StartupConfigLogger(Environment environment) {
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logConfig() {
        LOGGED_PROPERTIES.forEach(property -> log.info("{}={}", property, environment.getProperty(property,
            "not set")));
    }
}
