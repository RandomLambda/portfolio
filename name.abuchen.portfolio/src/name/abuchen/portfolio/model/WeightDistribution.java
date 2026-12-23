package name.abuchen.portfolio.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ObjIntConsumer;

import name.abuchen.portfolio.money.Values;

/**
 * Splits investment vehicles into buckets with the weights valid on a date.
 * What the assignments leave free goes to the bucket for unassigned values.
 */
public final class WeightDistribution<K>
{
    private record Share<K>(K bucket, Classification.Assignment assignment) {
    }

    private final Map<InvestmentVehicle, List<Share<K>>> shares = new LinkedHashMap<>();

    /** Registers a vehicle that may not be assigned at all. */
    public void include(InvestmentVehicle vehicle)
    {
        shares.computeIfAbsent(vehicle, v -> new ArrayList<>());
    }

    public void add(K bucket, Classification.Assignment assignment)
    {
        shares.computeIfAbsent(assignment.getInvestmentVehicle(), v -> new ArrayList<>())
                        .add(new Share<>(bucket, assignment));
    }

    public Set<InvestmentVehicle> getVehicles()
    {
        return Collections.unmodifiableSet(shares.keySet());
    }

    /**
     * Splits dated amounts of a vehicle among the buckets, using the weights
     * valid on each date. Amounts that split the same way are summed first, so
     * the rounding does not depend on their number. No bucket gets more than
     * what the ones before have left of an amount.
     */
    public Map<K, Long> split(InvestmentVehicle vehicle, Map<LocalDate, Long> values, K unassigned)
    {
        var sums = new LinkedHashMap<List<Map.Entry<K, Integer>>, Long>();
        values.forEach((date, value) -> {
            var weights = new ArrayList<Map.Entry<K, Integer>>();
            forEachShare(vehicle, date, unassigned, (bucket, weight) -> weights.add(Map.entry(bucket, weight)));
            sums.merge(weights, value, Long::sum);
        });

        var result = new LinkedHashMap<K, Long>();
        sums.forEach((weights, sum) -> {
            long remaining = sum;
            int remainingWeight = Classification.ONE_HUNDRED_PERCENT;

            for (var weight : weights)
            {
                long share = weight.getValue() < remainingWeight ? BigDecimal.valueOf(remaining)
                                .multiply(BigDecimal.valueOf(weight.getValue()), Values.MC)
                                .divide(BigDecimal.valueOf(remainingWeight), Values.MC)
                                .setScale(0, RoundingMode.HALF_DOWN).longValue() : remaining;

                result.merge(weight.getKey(), share, Long::sum);
                remaining -= share;
                remainingWeight -= weight.getValue();
            }
        });

        return result;
    }

    /** Calls the consumer for every bucket with its non-zero weight. */
    public void forEachShare(InvestmentVehicle vehicle, LocalDate date, K unassigned, ObjIntConsumer<K> consumer)
    {
        int assigned = 0;

        for (var share : shares.getOrDefault(vehicle, List.of()))
        {
            int weight = share.assignment().getWeight(date);
            assigned += weight;

            if (weight != 0)
                consumer.accept(share.bucket(), weight);
        }

        if (assigned < Classification.ONE_HUNDRED_PERCENT)
            consumer.accept(unassigned, Classification.ONE_HUNDRED_PERCENT - assigned);
    }
}
