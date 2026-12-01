package cn.cangling.ontology.server;

import cn.cangling.ontology.core.MetadataException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(MetadataException.class)
    public ResponseEntity<ProblemDetail> handleMetadata(MetadataException ex) {
        HttpStatus status = switch (ex.kind()) {
            case VALIDATION -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        var problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("code", ex.kind().name());
        return ResponseEntity.status(status).body(problem);
    }
}
