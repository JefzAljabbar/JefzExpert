//+------------------------------------------------------------------+
//| JefzDaily.mq4 - beberapa lapis posisi terbuka sekaligus (dibuat JefzExpert)
//| Tiap lapis punya TP sendiri, tanpa stop loss. Lapis baru dibuka begitu ada yang tertutup.
//+------------------------------------------------------------------+
#property copyright "JefzExpert"
#property strict

extern int    MagicNumber = 20261207;
extern double LotPer1000  = 0.001;  // lot tiap lapis per 1000 saldo (0.001 = lot 0.01 untuk saldo 10000)
extern int    Layers      = 3;      // jumlah lapis posisi terbuka bersamaan
extern int    LayerGap    = 2500;   // jarak minimum antar lapis (poin)
extern int    LayerTP     = 1500;   // TP tiap lapis (poin), tutup hanya saat profit
extern int    MaxSpread   = 300;    // maks spread untuk entri (poin)
extern int    FastMA      = 30;     // MA M1 untuk arah entri (kembali ke rata-rata)
extern int    Slippage    = 5;

int OnInit(){ return(INIT_SUCCEEDED); }

double NormLot(double lot)
{
   double st = MarketInfo(Symbol(), MODE_LOTSTEP);
   double mn = MarketInfo(Symbol(), MODE_MINLOT);
   double mx = MarketInfo(Symbol(), MODE_MAXLOT);
   if(st <= 0) st = 0.01;
   lot = MathFloor(lot / st + 0.0000001) * st;
   if(lot > mx) lot = mx;
   if(lot < mn) lot = mn;
   return(NormalizeDouble(lot, 3));
}

void OnTick()
{
   int n = 0;
   double nearest = 1000000;
   for(int i = OrdersTotal() - 1; i >= 0; i--)
   {
      if(!OrderSelect(i, SELECT_BY_POS, MODE_TRADES)) continue;
      if(OrderSymbol() != Symbol() || OrderMagicNumber() != MagicNumber) continue;
      if(OrderType() != OP_BUY && OrderType() != OP_SELL) continue;
      n++;
      double d = MathAbs(OrderOpenPrice() - Bid);
      if(d < nearest) nearest = d;
   }
   if(n >= Layers) return;
   if((Ask - Bid) / Point > MaxSpread) return;
   if(n > 0 && nearest < LayerGap * Point) return;

   double ma = iMA(NULL, PERIOD_M1, FastMA, 0, MODE_SMA, PRICE_CLOSE, 0);
   double lot = NormLot(AccountBalance() / 1000.0 * LotPer1000);
   RefreshRates();
   if(Bid > ma)
   {
      if(OrderSend(Symbol(), OP_SELL, lot, Bid, Slippage, 0, NormalizeDouble(Bid - LayerTP * Point, Digits), "JefzDaily", MagicNumber, 0, clrRed) < 0)
         Print("Sell gagal: ", GetLastError());
   }
   else
   {
      if(OrderSend(Symbol(), OP_BUY, lot, Ask, Slippage, 0, NormalizeDouble(Ask + LayerTP * Point, Digits), "JefzDaily", MagicNumber, 0, clrBlue) < 0)
         Print("Buy gagal: ", GetLastError());
   }
}
