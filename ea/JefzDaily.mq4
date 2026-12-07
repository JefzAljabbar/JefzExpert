//+------------------------------------------------------------------+
//| JefzDaily.mq4 - target harian + batas rugi harian (dibuat JefzExpert)
//| Grid kecil + martingale lunak, berhenti trading bila target hari tercapai
//+------------------------------------------------------------------+
#property copyright "JefzExpert"
#property strict

extern int    MagicNumber   = 20261207;
extern double LotPer1000    = 0.01;   // lot awal per 1000 saldo
extern double LotMultiplier = 1.3;    // pengali lot tiap level
extern int    MaxLevels     = 10;      // maks posisi per keranjang
extern int    GridStep      = 4000;   // jarak antar level (poin)
extern double BasketTPPct   = 0.50;   // target keranjang (% saldo)
extern double DayTargetPct  = 0.50;   // berhenti hari ini bila ekuitas naik x% dari awal hari
extern double DayLossPct    = 20.0;   // tutup semua & berhenti hari ini bila ekuitas turun x% (makin besar = hari profit makin sering, tapi hari rugi makin dalam)
extern int    MaxSpread     = 300;    // maks spread untuk entri (poin)
extern int    FastMA        = 30;     // MA M1 untuk arah entri (kembali ke rata-rata)
extern int    Slippage      = 5;

int    DayId   = -1;
double DayEq   = 0;
bool   DayDone = false;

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
   int d = (int)MathFloor(TimeCurrent() / 86400.0);
   if(d != DayId) { DayId = d; DayEq = AccountEquity(); DayDone = false; }
   if(DayDone) return;

   double pl = AccountEquity() - DayEq;
   if(pl >= DayEq * DayTargetPct / 100.0 || pl <= -DayEq * DayLossPct / 100.0)
   {
      CloseAll();
      DayDone = true;
      Comment("Hari ini selesai: ", DoubleToString(pl, 2));
      return;
   }

   int mkt = 0, dir = -1;
   double lastLot = 0, lastPrice = 0, profit = 0;
   Scan(mkt, dir, lastLot, lastPrice, profit);
   Comment("Posisi ", mkt, "  P/L hari ", DoubleToString(pl, 2), "  Target ", DoubleToString(DayEq * DayTargetPct / 100.0, 2));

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
   double step = GridStep * Point;
   double nl = NormLot(lastLot * LotMultiplier);
   if(dir == OP_BUY  && Ask <= lastPrice - step) OpenMarket(OP_BUY, nl);
   if(dir == OP_SELL && Bid >= lastPrice + step) OpenMarket(OP_SELL, nl);
}
