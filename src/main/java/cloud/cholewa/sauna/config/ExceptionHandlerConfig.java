package cloud.cholewa.sauna.config;

import cloud.cholewa.commons.error.GlobalErrorExceptionHandler;
import cloud.cholewa.commons.error.processor.DomainExceptionProcessor;
import cloud.cholewa.sauna.error.InvalidAutomationException;
import cloud.cholewa.sauna.error.InvalidRangeException;
import cloud.cholewa.sauna.error.InvalidStateException;
import cloud.cholewa.sauna.error.NoSessionException;
import cloud.cholewa.sauna.error.PreheatUnreachableException;
import cloud.cholewa.sauna.error.RegistryUnavailableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import cloud.cholewa.sauna.error.SaunaError;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.webflux.error.ErrorAttributes;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.codec.ServerCodecConfigurer;

import java.util.Map;

import static java.util.Map.entry;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

//the error contract of cholewa-commons (ErrorMessage with its code) for every error of the service, with the processors
//of its domain errors
@Configuration
public class ExceptionHandlerConfig {

    @Bean
    @Order(-2)
    public GlobalErrorExceptionHandler globalErrorExceptionHandler(
        final ErrorAttributes errorAttributes,
        final WebProperties webProperties,
        final ApplicationContext applicationContext,
        final ServerCodecConfigurer serverCodecConfigurer
    ) {
        final GlobalErrorExceptionHandler globalErrorExceptionHandler = new GlobalErrorExceptionHandler(
            errorAttributes, webProperties.getResources(), applicationContext, serverCodecConfigurer
        );

        globalErrorExceptionHandler.withCustomErrorProcessor(
            Map.ofEntries(
                //HAS-592: the history of the cabin over a range the API refuses (HAS-593: the sessions too)
                entry(InvalidRangeException.class, new DomainExceptionProcessor(BAD_REQUEST, SaunaError.INVALID_RANGE)),
                //HAS-593: the end by hand
                entry(NoSessionException.class, new DomainExceptionProcessor(CONFLICT, SaunaError.NO_SESSION)),
                entry(UnknownMemberException.class,
                    new DomainExceptionProcessor(BAD_REQUEST, SaunaError.UNKNOWN_MEMBER)),
                entry(RegistryUnavailableException.class,
                    new DomainExceptionProcessor(SERVICE_UNAVAILABLE, SaunaError.REGISTRY_UNAVAILABLE)),
                //HAS-595: the command of the preheat plug
                entry(PreheatUnreachableException.class,
                    new DomainExceptionProcessor(SERVICE_UNAVAILABLE, SaunaError.PREHEAT_UNREACHABLE)),
                entry(InvalidStateException.class, new DomainExceptionProcessor(BAD_REQUEST, SaunaError.INVALID_STATE)),
                //HAS-596: the switch of the automation of the preheat
                entry(InvalidAutomationException.class,
                    new DomainExceptionProcessor(BAD_REQUEST, SaunaError.INVALID_AUTOMATION))
            )
        );

        return globalErrorExceptionHandler;
    }
}
