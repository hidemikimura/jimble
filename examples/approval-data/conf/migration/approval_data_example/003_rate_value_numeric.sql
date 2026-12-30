# レートに小数を持たせる。
#
# bigint では 151.25 が書けない。double にもしない——掛けて金額を出すので、2進の誤差を入れたくない。
# codegen.exact_types = true なので、アクセサは BigDecimal になる。

# --- !Ups

alter table rate alter column value type numeric(12, 4);

# --- !Downs

alter table rate alter column value type bigint;
