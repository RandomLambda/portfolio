package name.abuchen.portfolio.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The weights of one investment vehicle over time as a table: one column per
 * classification, one row per date from which weights change. The first row,
 * {@link #BEGINNING}, holds the initial weights.
 */
public final class WeightTimeline<K>
{
    public static final LocalDate BEGINNING = LocalDate.MIN;

    private final Set<K> columns = new LinkedHashSet<>();
    private final TreeMap<LocalDate, Map<K, Integer>> rows = new TreeMap<>();

    public WeightTimeline()
    {
        rows.put(BEGINNING, new LinkedHashMap<>());
    }

    public static <K> WeightTimeline<K> of(Map<K, Classification.Assignment> assignments)
    {
        var timeline = new WeightTimeline<K>();

        assignments.values().forEach(a -> a.getHistory()
                        .forEach(e -> timeline.rows.putIfAbsent(e.validFrom(), new LinkedHashMap<>())));

        assignments.forEach((column, assignment) -> {
            timeline.columns.add(column);
            timeline.rows.forEach((date, row) -> row.put(column,
                            date.equals(BEGINNING) ? assignment.getInitialWeight() : assignment.getWeight(date)));
        });

        return timeline;
    }

    public static WeightTimeline<Classification> of(Taxonomy taxonomy, InvestmentVehicle vehicle)
    {
        var assignments = new LinkedHashMap<Classification, Classification.Assignment>();

        taxonomy.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification, Classification.Assignment assignment)
            {
                if (!assignment.getInvestmentVehicle().equals(vehicle))
                    return;

                assignments.merge(classification, assignment, (first, second) -> {
                    var sum = first.copyWith(vehicle);
                    sum.addWeights(second, Integer.MAX_VALUE);
                    return sum;
                });
            }
        });

        return of(assignments);
    }

    /**
     * Writes the table back into the taxonomy: updates, creates and removes the
     * assignments of the vehicle.
     */
    public static void apply(WeightTimeline<Classification> timeline, Taxonomy taxonomy, InvestmentVehicle vehicle)
    {
        var pending = new LinkedHashSet<>(timeline.columns);

        taxonomy.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification, Classification.Assignment assignment)
            {
                if (!assignment.getInvestmentVehicle().equals(vehicle))
                    return;

                if (pending.remove(classification) && timeline.isHeld(classification))
                    timeline.applyTo(classification, assignment);
                else
                    classification.removeAssignment(assignment);
            }
        });

        for (var classification : pending)
        {
            if (!timeline.isHeld(classification))
                continue;

            var assignment = new Classification.Assignment(vehicle);
            assignment.setRank(Integer.MAX_VALUE);
            timeline.applyTo(classification, assignment);
            classification.addAssignment(assignment);
        }
    }

    public List<K> getColumns()
    {
        return List.copyOf(columns);
    }

    /** All dates in ascending order, starting with {@link #BEGINNING}. */
    public List<LocalDate> getDates()
    {
        return List.copyOf(rows.keySet());
    }

    public int getWeight(K column, LocalDate date)
    {
        return rows.floorEntry(date).getValue().getOrDefault(column, 0);
    }

    public int getTotal(LocalDate date)
    {
        return rows.floorEntry(date).getValue().values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Sets a cell of an existing row. */
    public void setWeight(K column, LocalDate date, int weight)
    {
        var row = rows.get(date);
        if (row == null || !columns.contains(column))
            throw new IllegalArgumentException(date + " " + column); //$NON-NLS-1$

        row.put(column, weight);
    }

    /** Adds a column with a weight of zero on all dates. */
    public void addColumn(K column)
    {
        if (columns.add(Objects.requireNonNull(column)))
            rows.values().forEach(row -> row.put(column, 0));
    }

    /** Adds a row with the weights valid on that date. */
    public void addRow(LocalDate date)
    {
        if (!rows.containsKey(date))
            rows.put(date, new LinkedHashMap<>(rows.floorEntry(date).getValue()));
    }

    public void removeRow(LocalDate date)
    {
        if (BEGINNING.equals(date))
            throw new IllegalArgumentException();

        rows.remove(date);
    }

    public Optional<LocalDate> getFirstOverAllocation()
    {
        return rows.keySet().stream().filter(d -> getTotal(d) > Classification.ONE_HUNDRED_PERCENT).findFirst();
    }

    /** True if the column has a weight on any date. */
    public boolean isHeld(K column)
    {
        return rows.values().stream().anyMatch(row -> row.getOrDefault(column, 0) != 0);
    }

    /** True if any weight differs from the row before. */
    public boolean hasChanges()
    {
        var initial = rows.get(BEGINNING);
        return rows.values().stream().anyMatch(row -> !row.equals(initial));
    }

    public void applyTo(K column, Classification.Assignment assignment)
    {
        var changes = new ArrayList<DatedValues.Entry<Integer>>();
        rows.tailMap(BEGINNING, false)
                        .forEach((date, row) -> changes.add(new DatedValues.Entry<>(date, row.get(column))));

        assignment.setHistory(rows.get(BEGINNING).getOrDefault(column, 0), changes);
    }

    public WeightTimeline<K> copy()
    {
        var copy = new WeightTimeline<K>();
        copy.columns.addAll(columns);
        rows.forEach((date, row) -> copy.rows.put(date, new LinkedHashMap<>(row)));
        return copy;
    }
}
