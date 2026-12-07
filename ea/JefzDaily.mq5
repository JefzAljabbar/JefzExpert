//+------------------------------------------------------------------+
//| JefzDaily.mq5 - target harian + batas rugi harian (dibuat JefzExpert)
//| Grid kecil + martingale lunak. Untuk akun HEDGING.
//+------------------------------------------------------------------+
#property copyright "JefzExpert"
#property strict
#include <Trade\Trade.mqh>

input long   MagicNumber   = 20261207;
input double LotPer1000    = 0.01;   // lot awal per 1000 saldo
input double LotMultiplier = 1.3;    // pengali lot tiap level
input int    MaxLevels     = 10;     // maks posisi per keranjang
input int    GridStep      = 4000;   // jarak antar level (poin)
input double BasketTPPct   = 0.50;   // target keranjang (% saldo)
input double DayTargetPct  = 0.50;   // berhenti hari ini bila ekuitas naik x% dari awal hari
input double DayLossPct    = 20.0;   // tutup semua & berhenti hari ini bila ekuitas turun x% (makin besar = hari profit makin sering, tapi hari rugi makin dalam)
input int    MaxSpread     = 300;    // maks spread untuk entri (poin)
input int    FastMA        = 30;     // rata-rata close M1 untuk arah entri (kembali ke rata-rata)

CTrade trade;
int    DayId   = -1;
double DayEq   = 0;
bool   DayDone = false;

int OnInit()
{
   trade.SetExpertMagicNumber(MagicNumber);
   trade.SetDeviationInPoints(5);
   return(INIT_SUCCEEDED);
}

double NormLot(double lot)
{
   double st = SymbolInfoDouble(_Symbol, SYMBOL_VOLUME_STEP);
   double mn = SymbolInfoDouble(_Symbol, SYMBOL_VOLUME_MIN);
   double mx = SymbolInfoDouble(_Symbol, SYMBOL_VOLUME_MAX);
   if(st <= 0) st = 0.01;
   lot = MathFloor(lot / st + 0.0000001) * st;
   if(lot > mx) lot = mx;
   if(lot < mn) lot = mn;
   return(NormalizeDouble(lot, 3));
}

void Scan(int &mkt, int &dir, double &lastLot, double &lastPrice, double &profit)
{
   mkt = 0; dir = -1; lastLot = 0; lastPrice = 0; profit = 0;
   ulong lastTicket = 0;
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong tk = PositionGetTicket(i);
      if(tk == 0) continue;
      if(PositionGetString(POSITION_SYMBOL) != _Symbol) continue;
      if(PositionGetInteger(POSITION_MAGIC) != MagicNumber) continue;
      mkt++;
      dir = (int)PositionGetInteger(POSITION_TYPE);
      profit += PositionGetDouble(POSITION_PROFIT) + PositionGetDouble(POSITION_SWAP);
      if(tk > lastTicket)
      {
         lastTicket = tk;
         lastLot = PositionGetDouble(POSITION_VOLUME);
         lastPrice = PositionGetDouble(POSITION_PRICE_OPEN);
      }
   }
}

void CloseAll()
{
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong tk = PositionGetTicket(i);
      if(tk == 0) continue;
      if(PositionGetString(POSITION_SYMBOL) != _Symbol) continue;
      if(PositionGetInteger(POSITION_MAGIC) != MagicNumber) continue;
      if(!trade.PositionClose(tk)) Print("Close gagal: ", trade.ResultRetcode());
   }
}

double FastAvg()
{
   double s = 0;
   for(int i = 0; i < FastMA; i++) s += iClose(_Symbol, PERIOD_M1, i);
   return(s / FastMA);
}

void OnTick()
{
   int d = (int)MathFloor(TimeCurrent() / 86400.0);
   if(d != DayId) { DayId = d; DayEq = AccountInfoDouble(ACCOUNT_EQUITY); DayDone = false; }
   if(DayDone) return;

   double eq = AccountInfoDouble(ACCOUNT_EQUITY);
   double bal = AccountInfoDouble(ACCOUNT_BALANCE);
   double pl = eq - DayEq;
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

   double ask = SymbolInfoDouble(_Symbol, SYMBOL_ASK);
   double bid = SymbolInfoDouble(_Symbol, SYMBOL_BID);
   if(mkt == 0)
   {
      if((ask - bid) / _Point > MaxSpread) return;
      double lot = NormLot(bal / 1000.0 * LotPer1000);
      if(bid > FastAvg()) trade.Sell(lot, _Symbol, 0, 0, 0, "JefzDaily");
      else                trade.Buy(lot, _Symbol, 0, 0, 0, "JefzDaily");
      return;
   }

   if(profit >= bal * BasketTPPct / 100.0) { CloseAll(); return; }
   if(mkt >= MaxLevels) return;
   double step = GridStep * _Point;
   double nl = NormLot(lastLot * LotMultiplier);
   if(dir == POSITION_TYPE_BUY  && ask <= lastPrice - step) trade.Buy(nl, _Symbol, 0, 0, 0, "JefzDaily");
   if(dir == POSITION_TYPE_SELL && bid >= lastPrice + step) trade.Sell(nl, _Symbol, 0, 0, 0, "JefzDaily");
}
