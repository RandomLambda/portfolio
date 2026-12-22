package name.abuchen.portfolio.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Changes of a value over time. Each entry is valid from its date until the
 * next entry. Before the first entry there is no value here: the owner holds
 * the initial one.
 */
public final class DatedValues<T>
{
    public record Entry<T>(LocalDate validFrom, T value) {
    }

    private final TreeMap<LocalDate, T> values = new TreeMap<>();

    public boolean isEmpty()
    {
        return values.isEmpty();
    }

    /** The latest entry on or before the given date. */
    public Optional<Entry<T>> getEntry(LocalDate date)
    {
        var entry = values.floorEntry(Objects.requireNonNull(date));
        return entry == null ? Optional.empty() : Optional.of(new Entry<>(entry.getKey(), entry.getValue()));
    }

    public Optional<T> getValue(LocalDate date)
    {
        return getEntry(date).map(Entry::value);
    }

    /**
     * Sets the value from the given date on; replaces an existing entry for
     * exactly that date.
     */
    public void put(LocalDate validFrom, T value)
    {
        values.put(Objects.requireNonNull(validFrom), Objects.requireNonNull(value));
    }

    public boolean remove(LocalDate validFrom)
    {
        return values.remove(validFrom) != null;
    }

    public List<Entry<T>> getEntries()
    {
        return values.entrySet().stream().<Entry<T>>map(e -> new Entry<>(e.getKey(), e.getValue())).toList();
    }

    public DatedValues<T> copy()
    {
        var copy = new DatedValues<T>();
        copy.values.putAll(values);
        return copy;
    }

    @Override
    public boolean equals(Object obj)
    {
        if (this == obj)
            return true;
        if (!(obj instanceof DatedValues<?> other))
            return false;
        return values.equals(other.values);
    }

    @Override
    public int hashCode()
    {
        return values.hashCode();
    }

    @Override
    public String toString()
    {
        return values.entrySet().stream().map(Map.Entry::toString).toList().toString();
    }
}
