package name.abuchen.portfolio.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ObjIntConsumer;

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
