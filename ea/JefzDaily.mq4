//+------------------------------------------------------------------+
//| JefzDaily.mq4 - terus trading, tanpa stop loss (dibuat JefzExpert)
//| Keranjang grid kecil: tutup hanya saat profit, buka keranjang baru terus-menerus
//+------------------------------------------------------------------+
#property copyright "JefzExpert"
#property strict

extern int    MagicNumber   = 20261207;
extern double LotPer1000    = 0.002;  // lot awal per 1000 saldo (0.002 = lot 0.01 untuk saldo 5000)
extern double LotMultiplier = 1.3;    // pengali lot tiap level
extern int    MaxLevels     = 1;      // maks posisi per keranjang (1 = tanpa grid, paling aman)
extern int    GridStep      = 4000;   // jarak antar level (poin)
extern double BasketTPPct   = 0.03;   // target tutup keranjang (% saldo), tutup hanya saat profit
extern int    MaxSpread     = 300;    // maks spread untuk entri (poin)
extern int    FastMA        = 30;     // MA M1 untuk arah entri (kembali ke rata-rata)
extern double GridGrow      = 1.15;   // jarak level berikutnya x kali ini
extern double EmergencyEqPct = 0.0;  // darurat: tutup semua bila ekuitas < x% saldo (0 = mati, tidak pernah realisasi rugi)
extern int    Slippage      = 5;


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

void Scan(int &mkt, int &dir, double &lastLot, double &lastPrice, double &profit)
{
   mkt = 0; dir = -1; lastLot = 0; lastPrice = 0; profit = 0;
   int lastTicket = 0;
   for(int i = OrdersTotal() - 1; i >= 0; i--)
   {
      if(!OrderSelect(i, SELECT_BY_POS, MODE_TRADES)) continue;
      if(OrderSymbol() != Symbol() || OrderMagicNumber() != MagicNumber) continue;
      int t = OrderType();
      if(t != OP_BUY && t != OP_SELL) continue;
      mkt++;
      dir = t;
      profit += OrderProfit() + OrderSwap() + OrderCommission();
      if(OrderTicket() > lastTicket)
      {
         lastTicket = OrderTicket();
         lastLot = OrderLots();
         lastPrice = OrderOpenPrice();
      }
   }
}

void CloseAll()
{
   for(int i = OrdersTotal() - 1; i >= 0; i--)
   {
      if(!OrderSelect(i, SELECT_BY_POS, MODE_TRADES)) continue;
      if(OrderSymbol() != Symbol() || OrderMagicNumber() != MagicNumber) continue;
      int t = OrderType();
      RefreshRates();
      if(t == OP_BUY)       OrderClose(OrderTicket(), OrderLots(), Bid, Slippage, clrNONE);
      else if(t == OP_SELL) OrderClose(OrderTicket(), OrderLots(), Ask, Slippage, clrNONE);
      else                  OrderDelete(OrderTicket());
   }
}

void OpenMarket(int type, double lot)
{
   RefreshRates();
   double price = (type == OP_BUY) ? Ask : Bid;
   int tk = OrderSend(Symbol(), type, lot, price, Slippage, 0, 0, "JefzDaily", MagicNumber, 0, (type == OP_BUY) ? clrBlue : clrRed);
   if(tk < 0) Print("OrderSend gagal: ", GetLastError());
}

void OnTick()
{
   if(EmergencyEqPct > 0 && AccountEquity() < AccountBalance() * EmergencyEqPct / 100.0)
   {
      CloseAll();
      Comment("Darurat: ekuitas di bawah batas, semua ditutup.");
      return;
   }

   int mkt = 0, dir = -1;
   double lastLot = 0, lastPrice = 0, profit = 0;
   Scan(mkt, dir, lastLot, lastPrice, profit);
   Comment("Posisi ", mkt, "  P/L keranjang ", DoubleToString(profit, 2));

   if(mkt == 0)
   {
      if((Ask - Bid) / Point > MaxSpread) return;
      double ma = iMA(NULL, PERIOD_M1, FastMA, 0, MODE_SMA, PRICE_CLOSE, 0);
      double lot = NormLot(AccountBalance() / 1000.0 * LotPer1000);
      if(Bid > ma) OpenMarket(OP_SELL, lot);
      else         OpenMarket(OP_BUY, lot);
      return;
   }

   if(profit >= AccountBalance() * BasketTPPct / 100.0) { CloseAll(); return; }
   if(mkt >= MaxLevels) return;
   double step = GridStep * Point * MathPow(GridGrow, mkt - 1);
   double nl = NormLot(lastLot * LotMultiplier);
   if(dir == OP_BUY  && Ask <= lastPrice - step) OpenMarket(OP_BUY, nl);
   if(dir == OP_SELL && Bid >= lastPrice + step) OpenMarket(OP_SELL, nl);
}
