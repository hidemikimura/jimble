package approval.data;

import db.approval_data_example.table_data.rate.AbstractRateData;

/**
 * レートの型付きアクセサ
 *
 * <p>
 * {@code codegen.exact_types = true} なので、{@code value()} は {@code BigDecimal} を返す（{@code numeric(12, 4)} の桁のまま）。
 * </p>
 */
public class RateData extends AbstractRateData<RateData> {
}
