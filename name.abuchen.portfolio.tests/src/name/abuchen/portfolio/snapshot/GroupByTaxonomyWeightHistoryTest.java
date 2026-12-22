package name.abuchen.portfolio.snapshot;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class GroupByTaxonomyWeightHistoryTest
{
    private static final LocalDate CHANGE = LocalDate.of(2020, 8, 1);

    private Map<String, Long> valuesByClassification(LocalDate date)
    {
        var client = new Client();
        var security = new SecurityBuilder().addPrice("2020-01-01", Values.Quote.factorize(100)).addTo(client);
        new PortfolioBuilder() //
                        .inbound_delivery(security, "2020-01-01", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000)) //
                        .addTo(client);

        var taxonomy = new Taxonomy("Regions");
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        var europe = new Classification(root, "europe", "Europe");
        var asia = new Classification(root, "asia", "Asia");
        root.addChild(europe);
        root.addChild(asia);

        var inEurope = new Classification.Assignment(security);
        inEurope.setHistory(Values.Weight.factor() * 100,
                        List.of(new DatedValues.Entry<>(CHANGE, Values.Weight.factor() * 60)));
        europe.addAssignment(inEurope);

        var inAsia = new Classification.Assignment(security);
        inAsia.setHistory(0, List.of(new DatedValues.Entry<>(CHANGE, Values.Weight.factor() * 30)));
        asia.addAssignment(inAsia);

        var snapshot = ClientSnapshot.create(client, new TestCurrencyConverter(), date);

        var answer = new LinkedHashMap<String, Long>();
        snapshot.groupByTaxonomy(taxonomy).asList()
                        .forEach(c -> answer.put(c.getClassification().getName(), c.getValuation().getAmount()));
        return answer;
    }

    @Test
    public void theWeightsOfTheSnapshotDateAreUsed()
    {
        var before = valuesByClassification(CHANGE.minusDays(1));

        assertThat(before.get("Europe"), is(Values.Amount.factorize(1000)));
        assertThat(before.containsKey("Asia"), is(false));

        var after = valuesByClassification(CHANGE);

        assertThat(after.get("Europe"), is(Values.Amount.factorize(600)));
        assertThat(after.get("Asia"), is(Values.Amount.factorize(300)));
        assertThat(after.get(name.abuchen.portfolio.Messages.LabelWithoutClassification),
                        is(Values.Amount.factorize(100)));
    }
}
