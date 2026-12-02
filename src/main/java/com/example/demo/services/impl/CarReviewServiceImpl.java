package com.example.demo.services.impl;

import com.example.demo.dto.car.CarReviewCreateDto;
import com.example.demo.dto.car.CarReviewDto;
import com.example.demo.dto.car.CarReviewStatsDto;
import com.example.demo.model.CarReview;
import com.example.demo.repository.CarRepository;
import com.example.demo.repository.CarReviewRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.CarReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CarReviewServiceImpl implements CarReviewService {

    private final CarRepository carRepository;
    private final CarReviewRepository carReviewRepository;
    private final UserRepository userRepository;

    @Override
    public void create(String carSlug, CarReviewCreateDto form) {

    }

    @Override
    public void create(String carSlug, String userEmail, CarReviewCreateDto form) {

        if (userEmail == null || userEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Rəy yazmaq üçün giriş et");
        }

        var u = userRepository.findByEmailIgnoreCase(userEmail.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "İstifadəçi tapılmadı"));

        var car = carRepository.findBySlugAndIsActiveTrue(carSlug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Avtomobil tapılmadı"));

        CarReview r = new CarReview();
        r.setCar(car);

        String fullName = (u.getFullName() != null && !u.getFullName().isBlank())
                ? u.getFullName().trim()
                : u.getEmail();

        r.setFullName(fullName);
        r.setEmail(u.getEmail());

        r.setPhotoUrl(u.getPhotoUrl());

        r.setMessage(form.getMessage() == null ? "" : form.getMessage().trim());
        r.setRating(form.getRating());

        r.setIsActive(true);
        r.setCreatedAt(LocalDateTime.now());

        carReviewRepository.save(r);
    }

    @Override
    public List<CarReviewDto> getActiveReviewsByCarSlug(String carSlug) {
        var car = carRepository.findBySlugAndIsActiveTrue(carSlug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Car tapılmadı"));

        return carReviewRepository.findAllByCar_IdAndIsActiveTrueOrderByCreatedAtDesc(car.getId())
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Override
    public Page<CarReviewDto> getActiveReviewsByCarSlug(String carSlug, int page, int size) {
        var car = carRepository.findBySlugAndIsActiveTrue(carSlug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Car tapılmadı"));

        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));

        return carReviewRepository.findByCar_IdAndIsActiveTrue(car.getId(), pageable)
                .map(this::toDto);
    }

    private CarReviewDto toDto(CarReview x) {
        CarReviewDto dto = new CarReviewDto();
        dto.setId(x.getId());
        dto.setFullName(x.getFullName());
        dto.setEmail(x.getEmail());
        dto.setRating(x.getRating());
        dto.setMessage(x.getMessage());
        dto.setCreatedAt(x.getCreatedAt());
        dto.setPhotoUrl(x.getPhotoUrl());
        return dto;
    }
}