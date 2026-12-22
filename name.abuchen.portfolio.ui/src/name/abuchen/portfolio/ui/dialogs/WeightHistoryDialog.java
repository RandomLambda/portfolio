package name.abuchen.portfolio.ui.dialogs;

import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.function.Function;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.CellEditor;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.EditingSupport;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.viewers.TextCellEditor;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.WeightTimeline;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.ui.Messages;
import name.abuchen.portfolio.ui.util.Colors;
import name.abuchen.portfolio.ui.util.NumberVerifyListener;
import name.abuchen.portfolio.ui.util.StringToCurrencyConverter;
import name.abuchen.portfolio.ui.util.text.DecimalKeypadSupport;

/**
 * Edits the weights of one investment vehicle in one taxonomy over time: one
 * row per date from which weights change, one column per classification.
 */
public class WeightHistoryDialog extends TitleAreaDialog
{
    private class WeightEditingSupport extends EditingSupport
    {
        private final Classification classification;

        public WeightEditingSupport(Classification classification)
        {
            super(viewer);
            this.classification = classification;
        }

        @Override
        protected CellEditor getCellEditor(Object element)
        {
            var editor = new TextCellEditor(viewer.getTable());
            var text = (Text) editor.getControl();
            text.addVerifyListener(new NumberVerifyListener());
            DecimalKeypadSupport.configure(text);
            return editor;
        }

        @Override
        protected boolean canEdit(Object element)
        {
            return true;
        }

        @Override
        protected Object getValue(Object element)
        {
            return Values.Weight.format(timeline.getWeight(classification, (LocalDate) element));
        }

        @Override
        protected void setValue(Object element, Object value)
        {
            try
            {
                long weight = new StringToCurrencyConverter(Values.Weight).convert(String.valueOf(value));
                timeline.setWeight(classification, (LocalDate) element,
                                (int) Math.clamp(weight, 0, Classification.ONE_HUNDRED_PERCENT));
                viewer.refresh();
                updateState();
            }
            catch (IllegalArgumentException e)
            {
                // not a number: keep the previous weight
            }
        }
    }

    private final Taxonomy taxonomy;
    private final String vehicleName;
    private final WeightTimeline<Classification> timeline;

    private Composite tableContainer;
    private TableViewer viewer;
    private Button removeDate;

    public WeightHistoryDialog(Shell parentShell, Taxonomy taxonomy, String vehicleName,
                    WeightTimeline<Classification> timeline)
    {
        super(parentShell);
        this.taxonomy = taxonomy;
        this.vehicleName = vehicleName;
        this.timeline = timeline.copy();
    }

    /** The edited weights. */
    public WeightTimeline<Classification> getTimeline()
    {
        return timeline;
    }

    @Override
    protected boolean isResizable()
    {
        return true;
    }

    @Override
    protected void configureShell(Shell shell)
    {
        super.configureShell(shell);
        shell.setText(Messages.DialogTitleWeightHistory);
    }

    @Override
    protected Control createDialogArea(Composite parent)
    {
        setTitle(vehicleName + " - " + taxonomy.getName()); //$NON-NLS-1$
        setMessage(Messages.DialogWeightHistoryDescription);

        var area = (Composite) super.createDialogArea(parent);

        var container = new Composite(area, SWT.NONE);
        GridDataFactory.fillDefaults().grab(true, true).applyTo(container);
        GridLayoutFactory.swtDefaults().applyTo(container);

        tableContainer = new Composite(container, SWT.NONE);
        GridDataFactory.fillDefaults().grab(true, true).hint(600, 200).applyTo(tableContainer);
        tableContainer.setLayout(new FillLayout());

        var buttons = new Composite(container, SWT.NONE);
        GridLayoutFactory.fillDefaults().numColumns(3).applyTo(buttons);

        createButton(buttons, Messages.LabelAddDate, this::addDate);
        removeDate = createButton(buttons, Messages.LabelRemoveDate, this::removeDate);
        createButton(buttons, Messages.LabelAddClassification, this::addClassification);

        createTable();

        return area;
    }

    private Button createButton(Composite parent, String label, Runnable action)
    {
        var button = new Button(parent, SWT.PUSH);
        button.setText(label);
        button.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
        return button;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent)
    {
        super.createButtonsForButtonBar(parent);
        updateState();
    }

    private void createTable()
    {
        // the number of columns depends on the classifications
        if (viewer != null)
            viewer.getTable().dispose();

        viewer = new TableViewer(tableContainer, SWT.BORDER | SWT.FULL_SELECTION);
        viewer.getTable().setHeaderVisible(true);
        viewer.getTable().setLinesVisible(true);
        viewer.setContentProvider(ArrayContentProvider.getInstance());

        addColumn(Messages.ColumnValidFrom, null, SWT.LEFT, this::formatDate);

        for (var classification : timeline.getColumns())
        {
            var column = addColumn(classification.getName(), classification.getPathName(false), SWT.RIGHT,
                            date -> Values.Weight.format(timeline.getWeight(classification, date)));
            column.setEditingSupport(new WeightEditingSupport(classification));
        }

        addColumn(Messages.ColumnSum, null, SWT.RIGHT, date -> Values.WeightPercent.format(timeline.getTotal(date)));

        viewer.addSelectionChangedListener(e -> updateState());
        viewer.setInput(timeline.getDates());

        tableContainer.layout();
        updateState();
    }

    private TableViewerColumn addColumn(String title, String tooltip, int style, Function<LocalDate, String> text)
    {
        var column = new TableViewerColumn(viewer, style);
        column.getColumn().setText(title);
        column.getColumn().setToolTipText(tooltip);
        column.getColumn().setWidth(110);
        column.setLabelProvider(new ColumnLabelProvider()
        {
            @Override
            public String getText(Object element)
            {
                return text.apply((LocalDate) element);
            }

            @Override
            public Color getForeground(Object element)
            {
                return isOverAllocated((LocalDate) element) ? Colors.BLACK : null;
            }

            @Override
            public Color getBackground(Object element)
            {
                return isOverAllocated((LocalDate) element) ? Colors.theme().warningBackground() : null;
            }
        });
        return column;
    }

    private boolean isOverAllocated(LocalDate date)
    {
        return timeline.getTotal(date) > Classification.ONE_HUNDRED_PERCENT;
    }

    private String formatDate(LocalDate date)
    {
        return WeightTimeline.BEGINNING.equals(date) ? Messages.LabelWeightHistoryBeginning : Values.Date.format(date);
    }

    private void addDate()
    {
        var existing = timeline.getDates();
        var dialog = new DateSelectionDialog(getShell(), date -> !existing.contains(date));
        if (dialog.open() != Window.OK)
            return;

        timeline.addRow(dialog.getSelection());
        viewer.setInput(timeline.getDates());
        viewer.setSelection(new StructuredSelection(dialog.getSelection()), true);
        updateState();
    }

    private void removeDate()
    {
        var date = (LocalDate) viewer.getStructuredSelection().getFirstElement();
        if (date == null || WeightTimeline.BEGINNING.equals(date))
            return;

        timeline.removeRow(date);
        viewer.setInput(timeline.getDates());
        updateState();
    }

    private void addClassification()
    {
        var dialog = new ListSelectionDialog(getShell(), new LabelProvider()
        {
            @Override
            public String getText(Object element)
            {
                return ((Classification) element).getPathName(false, 80);
            }
        });

        dialog.setTitle(taxonomy.getName());
        dialog.setMultiSelection(false);
        dialog.setElements(taxonomy.getRoot().getTreeElements());
        dialog.setDisabledElements(timeline.getColumns());

        if (dialog.open() != Window.OK || dialog.getResult().length == 0)
            return;

        timeline.addColumn((Classification) dialog.getResult()[0]);
        createTable();
    }

    private void updateState()
    {
        var overAllocation = timeline.getFirstOverAllocation();

        setErrorMessage(overAllocation.map(date -> MessageFormat.format(Messages.MsgWeightHistoryOverAllocated,
                        formatDate(date), Values.WeightPercent.format(timeline.getTotal(date)))).orElse(null));

        var ok = getButton(IDialogConstants.OK_ID);
        if (ok != null)
            ok.setEnabled(overAllocation.isEmpty());

        var date = (LocalDate) viewer.getStructuredSelection().getFirstElement();
        removeDate.setEnabled(date != null && !WeightTimeline.BEGINNING.equals(date));
    }
}
