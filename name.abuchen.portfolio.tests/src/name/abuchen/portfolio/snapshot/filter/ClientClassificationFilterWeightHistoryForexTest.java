package name.abuchen.portfolio.snapshot.filter;

import static name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType.CAPITAL_GAINS;
import static name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType.CURRENCY_GAINS;
import static name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType.FEES;
import static name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType.EARNINGS;
import static name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType.TRANSFERS;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.InvestmentVehicle;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot;
import name.abuchen.portfolio.snapshot.PerformanceIndex;
import name.abuchen.portfolio.util.Interval;

/**
 * Weight changes of instruments in a foreign currency. The price stays at 100
 * CHF while the Swiss franc jumps on the day the new weight is valid, so the
 * whole return is the currency gain.
 */
@SuppressWarnings("nls")
public class ClientClassificationFilterWeightHistoryForexTest
{
    private static final LocalDate START = LocalDate.of(2015, 1, 14);
    private static final LocalDate CHANGE = LocalDate.of(2015, 1, 15);
    private static final LocalDate END = LocalDate.of(2015, 1, 16);

    private static final double FX_RETURN = 1.2010 / 1.0128 - 1;

    private Client client;
    private Classification classification;

    @Before
    public void setUp()
    {
        client = new Client();
        client.setBaseCurrency(CurrencyUnit.EUR);

        var root = new Classification("root", "Root");
        classification = new Classification(root, "c", "C");
        root.addChild(classification);
    }

    private Security security()
    {
        var security = new SecurityBuilder("CHF") //
                        .addPrice("2014-12-31", Values.Quote.factorize(100)) //
                        .addTo(client);

        new PortfolioBuilder(new AccountBuilder().addTo(client)) //
                        .inbound_delivery(security, "2014-12-31", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000)) //
                        .addTo(client);

        return security;
    }

    private InvestmentVehicle account()
    {
        return new AccountBuilder("CHF") //
                        .deposit_("2014-12-31", Values.Amount.factorize(1000)) //
                        .addTo(client);
    }

    private void assign(InvestmentVehicle vehicle, int before, int after)
    {
        var assignment = new Classification.Assignment(vehicle);
        assignment.setHistory(before * Values.Weight.factor(),
                        List.of(new DatedValues.Entry<>(CHANGE, after * Values.Weight.factor())));
        classification.addAssignment(assignment);
    }

    private PerformanceIndex index(String currency)
    {
        var warnings = new ArrayList<Exception>();
        var index = PerformanceIndex.forClassification(client, new TestCurrencyConverter(currency), classification,
                        Interval.of(START, END), warnings);
        assertThat(warnings.isEmpty(), is(true));
        return index;
    }

    private ClientPerformanceSnapshot snapshot()
    {
        return index(CurrencyUnit.EUR).getClientPerformanceSnapshot().orElseThrow();
    }

    private Money eur(double amount)
    {
        return Money.of(CurrencyUnit.EUR, Values.Amount.factorize(amount));
    }

    @Test
    public void aSecurityThatGainsWeightKeepsItsCurrencyReturn()
    {
        assign(security(), 50, 100);

        assertThat(index(CurrencyUnit.EUR).getFinalAccumulatedPercentage(), closeTo(FX_RETURN, 1e-4));

        var snapshot = snapshot();
        // 500 CHF at the rate of the day before the change
        assertThat(snapshot.getValue(TRANSFERS), is(eur(416.32)));
        assertThat(snapshot.getValue(CAPITAL_GAINS), is(eur(154.72)));
    }

    @Test
    public void aSecurityThatEntersKeepsItsCurrencyReturn()
    {
        assign(security(), 0, 100);

        assertThat(index(CurrencyUnit.EUR).getClientPerformanceSnapshot().orElseThrow().getValue(TRANSFERS),
                        is(eur(832.64)));
        assertThat(snapshot().getValue(CAPITAL_GAINS), is(eur(154.72)));
    }

    @Test
    public void aSecurityThatLosesWeightKeepsItsCurrencyReturn()
    {
        assign(security(), 100, 50);

        assertThat(index(CurrencyUnit.EUR).getFinalAccumulatedPercentage(), closeTo(FX_RETURN, 1e-4));
    }

    @Test
    public void anAccountThatGainsWeightKeepsItsCurrencyReturn()
    {
        assign(account(), 50, 100);

        assertThat(index(CurrencyUnit.EUR).getFinalAccumulatedPercentage(), closeTo(FX_RETURN, 1e-4));

        var snapshot = snapshot();
        assertThat(snapshot.getValue(TRANSFERS), is(eur(416.32)));
        assertThat(snapshot.getValue(CURRENCY_GAINS), is(eur(154.72)));
        // the booking must not show up as anything else
        assertThat(snapshot.getValue(EARNINGS), is(eur(0)));
        assertThat(snapshot.getValue(FEES), is(eur(0)));
    }

    @Test
    public void anAccountThatLosesWeightKeepsItsCurrencyReturn()
    {
        assign(account(), 100, 50);

        assertThat(index(CurrencyUnit.EUR).getFinalAccumulatedPercentage(), closeTo(FX_RETURN, 1e-4));
    }

    @Test
    public void reportingInTheCurrencyOfTheInstrumentSeesNoReturn()
    {
        assign(security(), 50, 100);
        assign(account(), 50, 100);

        assertThat(index("CHF").getFinalAccumulatedPercentage(), closeTo(0, 1e-10));
    }
}
