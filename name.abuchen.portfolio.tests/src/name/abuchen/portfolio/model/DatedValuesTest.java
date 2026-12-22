package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.Test;

@SuppressWarnings("nls")
public class DatedValuesTest
{
    private static final LocalDate D2020 = LocalDate.of(2020, 8, 1);
    private static final LocalDate D2022 = LocalDate.of(2022, 1, 1);
    private static final LocalDate D2024 = LocalDate.of(2024, 6, 15);

    private DatedValues<Integer> threeEntries()
    {
        var values = new DatedValues<Integer>();
        values.put(D2020, 60);
        values.put(D2022, 53);
        values.put(D2024, 40);
        return values;
    }

    @Test
    public void emptyHasNoValue()
    {
        var values = new DatedValues<Integer>();

        assertThat(values.isEmpty(), is(true));
        assertThat(values.getValue(D2020), is(Optional.empty()));
        assertThat(values.getEntries().isEmpty(), is(true));
    }

    @Test
    public void thereIsNoValueBeforeTheFirstEntry()
    {
        assertThat(threeEntries().getValue(D2020.minusDays(1)), is(Optional.empty()));
        assertThat(threeEntries().getValue(LocalDate.MIN), is(Optional.empty()));
    }

    @Test
    public void getEntryReturnsDateOfTheValidEntry()
    {
        var entry = threeEntries().getEntry(D2022.plusDays(10)).orElseThrow();

        assertThat(entry.validFrom(), is(D2022));
        assertThat(entry.value(), is(53));
    }

    @Test
    public void entryIsValidOnItsOwnDate()
    {
        var values = threeEntries();

        assertThat(values.getValue(D2020), is(Optional.of(60)));
        assertThat(values.getValue(D2022), is(Optional.of(53)));
        assertThat(values.getValue(D2024), is(Optional.of(40)));
    }

    @Test
    public void dateBetweenEntriesUsesEarlierEntry()
    {
        var values = threeEntries();

        assertThat(values.getValue(D2022.minusDays(1)), is(Optional.of(60)));
        assertThat(values.getValue(D2022.plusDays(1)), is(Optional.of(53)));
        assertThat(values.getValue(D2024.minusDays(1)), is(Optional.of(53)));
    }

    @Test
    public void dateAfterLastEntryUsesLastValue()
    {
        assertThat(threeEntries().getValue(D2024.plusYears(50)), is(Optional.of(40)));
        assertThat(threeEntries().getValue(LocalDate.MAX), is(Optional.of(40)));
    }

    @Test
    public void entriesStaySortedByDateWhateverTheInsertionOrder()
    {
        var values = new DatedValues<Integer>();
        values.put(D2024, 40);
        values.put(D2020, 60);
        values.put(D2022, 53);

        assertThat(values.getEntries().stream().map(DatedValues.Entry::validFrom).toList(),
                        is(List.of(D2020, D2022, D2024)));
        assertThat(values.getEntries().stream().map(DatedValues.Entry::value).toList(), is(List.of(60, 53, 40)));
    }

    @Test
    public void putOnExistingDateReplacesValue()
    {
        var values = threeEntries();

        values.put(D2022, 55);

        assertThat(values.getEntries().size(), is(3));
        assertThat(values.getValue(D2022), is(Optional.of(55)));
    }

    @Test
    public void removeDropsEntryAndFallsBackToEarlierOne()
    {
        var values = threeEntries();

        assertThat(values.remove(D2022), is(true));

        assertThat(values.getEntries().size(), is(2));
        assertThat(values.getValue(D2022), is(Optional.of(60)));
    }

    @Test
    public void removeOfUnknownDateChangesNothing()
    {
        var values = threeEntries();

        assertThat(values.remove(D2022.plusDays(1)), is(false));
        assertThat(values.getEntries().size(), is(3));
    }

    @Test
    public void removingLastEntryEmptiesTheHistory()
    {
        var values = new DatedValues<Integer>();
        values.put(D2020, 60);

        values.remove(D2020);

        assertThat(values.isEmpty(), is(true));
        assertThat(values.getValue(D2020), is(Optional.empty()));
    }

    @Test(expected = UnsupportedOperationException.class)
    public void returnedEntriesCannotBeModified()
    {
        threeEntries().getEntries().clear();
    }

    @Test
    public void copyIsIndependentOfOriginal()
    {
        var original = threeEntries();
        var copy = original.copy();

        copy.put(D2022, 1);
        copy.remove(D2020);

        assertThat(original.getEntries().size(), is(3));
        assertThat(original.getValue(D2022), is(Optional.of(53)));
        assertThat(copy.getValue(D2022), is(Optional.of(1)));
    }

    @Test
    public void equalHistoriesAreEqual()
    {
        assertThat(threeEntries(), is(threeEntries()));
        assertThat(threeEntries().hashCode(), is(threeEntries().hashCode()));

        var other = threeEntries();
        other.put(D2022, 1);
        assertThat(threeEntries(), is(not(other)));
    }

    @Test(expected = NullPointerException.class)
    public void nullDateIsRejected()
    {
        new DatedValues<Integer>().put(null, 1);
    }

    @Test(expected = NullPointerException.class)
    public void nullValueIsRejected()
    {
        new DatedValues<Integer>().put(D2020, null);
    }
}
