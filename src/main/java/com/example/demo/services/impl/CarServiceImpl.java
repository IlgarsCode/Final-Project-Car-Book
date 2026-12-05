package com.example.demo.services.impl;

import com.example.demo.dto.car.*;
import com.example.demo.dto.enums.PricingRateType;
import com.example.demo.model.Car;
import com.example.demo.repository.CarPricingRepository;
import com.example.demo.repository.CarRepository;
import com.example.demo.repository.CarReviewRepository;
import com.example.demo.services.CarService;
import lombok.RequiredArgsConstructor;
import org.modelmapper.ModelMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CarServiceImpl implements CarService {

    private final CarRepository carRepository;
    private final CarReviewRepository carReviewRepository;
    private final CarPricingRepository carPricingRepository;
    private final ModelMapper modelMapper;

    @Override
    public List<CarListDto> getActiveCars() {
        return getActiveCars(null, null);
    }

    @Override
    public List<CarListDto> getActiveCars(String categorySlug) {
        return getActiveCars(categorySlug, null);
    }

    @Override
    public List<CarListDto> getActiveCars(String categorySlug, String segmentSlug) {

        boolean hasCat = categorySlug != null && !categorySlug.isBlank();
        boolean hasSeg = segmentSlug != null && !segmentSlug.isBlank();

        var cars = (!hasCat && !hasSeg)
                ? carRepository.findAllByIsActiveTrueOrderByIdDesc()
                : (hasCat && !hasSeg)
                ? carRepository.findAllByIsActiveTrueAndCategory_SlugOrderByIdDesc(categorySlug)
                : (!hasCat)
                ? carRepository.findAllByIsActiveTrueAndSegment_SlugOrderByIdDesc(segmentSlug)
                : carRepository.findAllByIsActiveTrueAndCategory_SlugAndSegment_SlugOrderByIdDesc(categorySlug, segmentSlug);

        List<Long> carIds = cars.stream().map(c -> c.getId()).toList();

        Map<Long, com.example.demo.model.CarPricing> pricingMap = new HashMap<>();
        if (!carIds.isEmpty()) {
            var pricings = carPricingRepository.findActiveByCarIds(carIds);
            for (var cp : pricings) {
                if (cp.getCar() != null && cp.getCar().getId() != null) {
                    pricingMap.put(cp.getCar().getId(), cp);
                }
            }
        }

        return cars.stream().map(car -> {
            CarListDto dto = new CarListDto();
            dto.setId(car.getId());
            dto.setTitle(car.getTitle());
            dto.setBrand(car.getBrand());
            dto.setYear(car.getYear());
            dto.setEngineVolume(car.getEngineVolume());
            dto.setImageUrl(car.getImageUrl());
            dto.setSlug(car.getSlug());

            var cp = pricingMap.get(car.getId());
            if (cp != null) {

                dto.setHourlyRate(safe(cp.getEffectiveHourlyRate()));
                dto.setDailyRate(safe(cp.getEffectiveDailyRate()));
                dto.setMonthlyLeasingRate(safe(cp.getEffectiveMonthlyLeasingRate()));

                dto.setBaseHourlyRate(safe(cp.getHourlyRate()));
                dto.setBaseDailyRate(safe(cp.getDailyRate()));
                dto.setBaseMonthlyLeasingRate(safe(cp.getMonthlyLeasingRate()));

                boolean hasDailyDiscount = Boolean.TRUE.equals(cp.getDailyDiscountActive())
                        && cp.getDailyDiscountPercent() != null
                        && cp.getDailyDiscountPercent().compareTo(BigDecimal.ZERO) > 0;

                dto.setHasDiscount(hasDailyDiscount);
                dto.setDiscountPercent(hasDailyDiscount ? cp.getDailyDiscountPercent() : null);

            } else {
                dto.setHourlyRate(BigDecimal.ZERO);
                dto.setDailyRate(BigDecimal.ZERO);
                dto.setMonthlyLeasingRate(BigDecimal.ZERO);
                dto.setHasDiscount(false);
                dto.setDiscountPercent(null);
            }

            return dto;
        }).toList();
    }

    @Override
    public CarDetailDto getCarDetailBySlug(String slug) {
        return getCarDetailBySlug(slug, PricingRateType.DAILY);
    }

    @Override
    public CarDetailDto getCarDetailBySlug(String slug, PricingRateType rateType) {

        var car = carRepository.findBySlugAndIsActiveTrue(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Car tapılmadı"));

        CarDetailDto dto = modelMapper.map(car, CarDetailDto.class);

        dto.setFeatures1(splitFeatures(car.getFeaturesCol1()));
        dto.setFeatures2(splitFeatures(car.getFeaturesCol2()));
        dto.setFeatures3(splitFeatures(car.getFeaturesCol3()));

        var pricingOpt = carPricingRepository.findActiveByCarSlug(slug);

        BigDecimal hourly = BigDecimal.ZERO, daily = BigDecimal.ZERO, leasing = BigDecimal.ZERO;
        BigDecimal baseHourly = BigDecimal.ZERO, baseDaily = BigDecimal.ZERO, baseLeasing = BigDecimal.ZERO;
        BigDecimal surcharge = BigDecimal.ZERO;

        boolean hasDiscount = false;
        BigDecimal discPercent = null;

        if (pricingOpt.isPresent()) {
            var cp = pricingOpt.get();

            // base
            baseHourly = safe(cp.getHourlyRate());
            baseDaily = safe(cp.getDailyRate());
            baseLeasing = safe(cp.getMonthlyLeasingRate());

            // effective
            hourly = safe(cp.getEffectiveHourlyRate());
            daily = safe(cp.getEffectiveDailyRate());
            leasing = safe(cp.getEffectiveMonthlyLeasingRate());

            surcharge = safe(cp.getFuelSurchargePerHour());

            switch (rateType) {
                case HOURLY -> {
                    hasDiscount = Boolean.TRUE.equals(cp.getHourlyDiscountActive())
                            && cp.getHourlyDiscountPercent() != null
                            && cp.getHourlyDiscountPercent().compareTo(BigDecimal.ZERO) > 0;
                    discPercent = hasDiscount ? cp.getHourlyDiscountPercent() : null;
                }
                case LEASING -> {
                    hasDiscount = Boolean.TRUE.equals(cp.getLeasingDiscountActive())
                            && cp.getLeasingDiscountPercent() != null
                            && cp.getLeasingDiscountPercent().compareTo(BigDecimal.ZERO) > 0;
                    discPercent = hasDiscount ? cp.getLeasingDiscountPercent() : null;
                }
                default -> { // DAILY
                    hasDiscount = Boolean.TRUE.equals(cp.getDailyDiscountActive())
                            && cp.getDailyDiscountPercent() != null
                            && cp.getDailyDiscountPercent().compareTo(BigDecimal.ZERO) > 0;
                    discPercent = hasDiscount ? cp.getDailyDiscountPercent() : null;
                }
            }
        }

        dto.setHourlyRate(hourly);
        dto.setDailyRate(daily);
        dto.setMonthlyLeasingRate(leasing);

        dto.setBaseHourlyRate(baseHourly);
        dto.setBaseDailyRate(baseDaily);
        dto.setBaseMonthlyLeasingRate(baseLeasing);

        dto.setFuelSurchargePerHour(surcharge);

        dto.setHasDiscount(hasDiscount);
        dto.setDiscountPercent(discPercent);

        dto.setSelectedRate(rateType.name());

        switch (rateType) {
            case HOURLY -> {
                dto.setDisplayPrice(hourly);
                dto.setDisplayUnit("/per hour");
            }
            case LEASING -> {
                dto.setDisplayPrice(leasing);
                dto.setDisplayUnit("/per month");
            }
            default -> {
                dto.setDisplayPrice(daily);
                dto.setDisplayUnit("/per day");
            }
        }

        // Reviews themselves are paged by CarReviewService on the page; here only the distribution is needed.
        CarReviewStatsDto stats = reviewStats(carReviewRepository.countActiveByRating(car.getId()));
        dto.setReviewStats(stats);
        return dto;
    }

    @Override
    public List<CarListDto> getRelatedCars(Long currentCarId, int limit) {

        var cars = carRepository.findAllByIsActiveTrueOrderByIdDesc()
                .stream()
                .filter(c -> !c.getId().equals(currentCarId))
                .limit(limit)
                .toList();

        List<Long> ids = cars.stream().map(c -> c.getId()).toList();
        Map<Long, com.example.demo.model.CarPricing> pricingMap = new HashMap<>();

        if (!ids.isEmpty()) {
            var pricings = carPricingRepository.findActiveByCarIds(ids);
            for (var cp : pricings) {
                if (cp.getCar() != null && cp.getCar().getId() != null) {
                    pricingMap.put(cp.getCar().getId(), cp);
                }
            }
        }

        return cars.stream().map(car -> {
            CarListDto dto = new CarListDto();
            dto.setId(car.getId());
            dto.setTitle(car.getTitle());
            dto.setBrand(car.getBrand());
            dto.setYear(car.getYear());
            dto.setEngineVolume(car.getEngineVolume());
            dto.setImageUrl(car.getImageUrl());
            dto.setSlug(car.getSlug());

            var cp = pricingMap.get(car.getId());
            if (cp != null) {

                dto.setDailyRate(safe(cp.getEffectiveDailyRate()));
                dto.setBaseDailyRate(safe(cp.getDailyRate()));

                boolean hasDailyDiscount = Boolean.TRUE.equals(cp.getDailyDiscountActive())
                        && cp.getDailyDiscountPercent() != null
                        && cp.getDailyDiscountPercent().compareTo(BigDecimal.ZERO) > 0;

                dto.setHasDiscount(hasDailyDiscount);
                dto.setDiscountPercent(hasDailyDiscount ? cp.getDailyDiscountPercent() : null);

            } else {
                dto.setDailyRate(BigDecimal.ZERO);
                dto.setHasDiscount(false);
                dto.setDiscountPercent(null);
            }
            return dto;
        }).toList();
    }

    @Override
    public Page<CarListDto> getActiveCarsPage(String categorySlug, String segmentSlug, int page, int size) {

        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));

        Page<Car> carsPage = carRepository.findActiveCars(categorySlug, segmentSlug, pageable);

        List<Long> carIds = carsPage.getContent().stream().map(Car::getId).toList();

        Map<Long, com.example.demo.model.CarPricing> pricingMap = new HashMap<>();
        if (!carIds.isEmpty()) {
            var pricings = carPricingRepository.findActiveByCarIds(carIds);
            for (var cp : pricings) {
                if (cp.getCar() != null && cp.getCar().getId() != null) {
                    pricingMap.put(cp.getCar().getId(), cp);
                }
            }
        }

        return carsPage.map(car -> {
            CarListDto dto = new CarListDto();
            dto.setId(car.getId());
            dto.setTitle(car.getTitle());
            dto.setBrand(car.getBrand());
            dto.setYear(car.getYear());
            dto.setEngineVolume(car.getEngineVolume());
            dto.setImageUrl(car.getImageUrl());
            dto.setSlug(car.getSlug());

            var cp = pricingMap.get(car.getId());
            if (cp != null) {

                dto.setHourlyRate(safe(cp.getEffectiveHourlyRate()));
                dto.setDailyRate(safe(cp.getEffectiveDailyRate()));
                dto.setMonthlyLeasingRate(safe(cp.getEffectiveMonthlyLeasingRate()));

                dto.setBaseHourlyRate(safe(cp.getHourlyRate()));
                dto.setBaseDailyRate(safe(cp.getDailyRate()));
                dto.setBaseMonthlyLeasingRate(safe(cp.getMonthlyLeasingRate()));

                boolean hasDailyDiscount = Boolean.TRUE.equals(cp.getDailyDiscountActive())
                        && cp.getDailyDiscountPercent() != null
                        && cp.getDailyDiscountPercent().compareTo(BigDecimal.ZERO) > 0;

                dto.setHasDiscount(hasDailyDiscount);
                dto.setDiscountPercent(hasDailyDiscount ? cp.getDailyDiscountPercent() : null);

            } else {
                dto.setHourlyRate(BigDecimal.ZERO);
                dto.setDailyRate(BigDecimal.ZERO);
                dto.setMonthlyLeasingRate(BigDecimal.ZERO);

                dto.setBaseHourlyRate(BigDecimal.ZERO);
                dto.setBaseDailyRate(BigDecimal.ZERO);
                dto.setBaseMonthlyLeasingRate(BigDecimal.ZERO);

                dto.setHasDiscount(false);
                dto.setDiscountPercent(null);
            }

            return dto;
        });
    }

    private static List<String> splitFeatures(String s) {
        if (s == null) return List.of();
        String normalized = s.replace("\r\n", "\n").trim();
        if (normalized.isBlank()) return List.of();

        String[] parts = normalized.split("\\n|,|;");
        if (parts.length == 1) return List.of(normalized);

        return Arrays.stream(parts)
                .map(String::trim)
                .filter(x -> !x.isBlank())
                .collect(Collectors.toList());
    }

    /** Builds the 1..5 star distribution from grouped counts (one query). */
    static CarReviewStatsDto reviewStats(List<CarReviewRepository.RatingCountView> rows) {
        long[] counts = new long[6];
        long total = 0;
        for (var row : rows) {
            total += row.getCnt();
            Integer r = row.getRating();
            if (r != null && r >= 1 && r <= 5) counts[r] += row.getCnt();
        }
        CarReviewStatsDto stats = new CarReviewStatsDto();
        stats.setTotal(total);
        stats.setCount1(counts[1]); stats.setCount2(counts[2]); stats.setCount3(counts[3]);
        stats.setCount4(counts[4]); stats.setCount5(counts[5]);
        stats.setPercent1(percent(counts[1], total)); stats.setPercent2(percent(counts[2], total));
        stats.setPercent3(percent(counts[3], total)); stats.setPercent4(percent(counts[4], total));
        stats.setPercent5(percent(counts[5], total));
        return stats;
    }

    private static int percent(long count, long total) {
        return total > 0 ? (int) Math.round(count * 100.0 / total) : 0;
    }

    private static BigDecimal safe(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
