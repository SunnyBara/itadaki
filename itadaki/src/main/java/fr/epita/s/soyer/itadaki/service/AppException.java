package fr.epita.s.soyer.itadaki.service;

import org.springframework.http.HttpStatus;

public class AppException extends RuntimeException {
    private final HttpStatus status;
    public AppException(HttpStatus status, String message) { super(message); this.status=status; }
    public HttpStatus status() { return status; }
}
