package fr.epita.s.soyer.itadaki.api;

import fr.epita.s.soyer.itadaki.service.AppException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.MissingServletRequestParameterException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log=LoggerFactory.getLogger(ApiExceptionHandler.class);
    @ExceptionHandler(AppException.class)
    ResponseEntity<ProblemDetail> application(AppException e) { return problem(e.status(),e.getMessage()); }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> tooLarge(Exception e) { return problem(HttpStatus.PAYLOAD_TOO_LARGE,"La photo dépasse 8 Mo."); }
    @ExceptionHandler({MethodArgumentNotValidException.class,ConstraintViolationException.class,
        HandlerMethodValidationException.class,MethodArgumentTypeMismatchException.class,
        MissingServletRequestPartException.class,HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> invalid(Exception e) {
        return problem(HttpStatus.BAD_REQUEST,"Vérifiez les données : photo, date, valeurs positives et champs obligatoires.");
    }
    @ExceptionHandler({HttpRequestMethodNotSupportedException.class,HttpMediaTypeNotSupportedException.class,
        NoResourceFoundException.class,MissingServletRequestParameterException.class})
    ResponseEntity<ProblemDetail> protocol(Exception e) {
        HttpStatus status=HttpStatus.valueOf(((ErrorResponse)e).getStatusCode().value());
        return problem(status,switch(status) {
            case NOT_FOUND -> "Cette ressource n'existe pas.";
            case METHOD_NOT_ALLOWED -> "Cette méthode HTTP n'est pas acceptée pour cette route.";
            case UNSUPPORTED_MEDIA_TYPE -> "Le format de cette requête n'est pas accepté.";
            default -> "Un paramètre obligatoire est manquant.";
        });
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        log.error("Erreur inattendue de l'API",e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR,"Une erreur interne est survenue. Réessayez dans quelques instants.");
    }
    private ResponseEntity<ProblemDetail> problem(HttpStatus status,String message) {
        ProblemDetail detail=ProblemDetail.forStatusAndDetail(status,message);
        detail.setTitle(switch(status) {
            case BAD_REQUEST -> "Données invalides";
            case NOT_FOUND -> "Repas introuvable";
            case BAD_GATEWAY -> "Analyse indisponible";
            case CONFLICT -> "Modification concurrente";
            case PAYLOAD_TOO_LARGE -> "Photo trop volumineuse";
            default -> "Erreur";
        });
        return ResponseEntity.status(status).body(detail);
    }
}
