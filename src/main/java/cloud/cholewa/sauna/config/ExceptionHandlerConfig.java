package cloud.cholewa.sauna.config;

import cloud.cholewa.commons.error.GlobalErrorExceptionHandler;
import cloud.cholewa.commons.error.processor.DomainExceptionProcessor;
import cloud.cholewa.sauna.error.InvalidRangeException;
import cloud.cholewa.sauna.error.SaunaError;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.webflux.error.ErrorAttributes;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.codec.ServerCodecConfigurer;

import java.util.Map;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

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
            Map.of(
                //HAS-592: the history of the cabin over a range the API refuses
                InvalidRangeException.class, new DomainExceptionProcessor(BAD_REQUEST, SaunaError.INVALID_RANGE)
            )
        );

        return globalErrorExceptionHandler;
    }
}
