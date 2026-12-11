package cl.duoc.ventas.negocio;

public class TicketAggregate {

    public long count;
    public long totalClp;

    public TicketAggregate() {
    }

    public TicketAggregate add(ProcessedSale sale) {
        count++;
        totalClp += sale.totalClp();
        return this;
    }
}
