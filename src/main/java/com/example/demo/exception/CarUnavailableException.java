package com.example.demo.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Thrown when one or more cars already have an active (car-blocking) order
 * that overlaps the requested rental period.
 */
public class CarUnavailableException extends ResponseStatusException {

    private final List<Long> busyCarIds;

    public CarUnavailableException(List<Long> busyCarIds, String message) {
        super(HttpStatus.CONFLICT, message);
        this.busyCarIds = List.copyOf(busyCarIds);
    }

    public List<Long> getBusyCarIds() {
        return busyCarIds;
    }
}
