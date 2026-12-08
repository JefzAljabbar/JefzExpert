//+------------------------------------------------------------------+
//| JefzDaily.mq5 - beberapa lapis posisi terbuka sekaligus (dibuat JefzExpert)
//| Tiap lapis punya TP sendiri, tanpa stop loss. Untuk akun HEDGING.
//+------------------------------------------------------------------+
#property copyright "JefzExpert"
#property strict
#include <Trade\Trade.mqh>

input long   MagicNumber = 20261207;
input double LotPer1000  = 0.001;  // lot tiap lapis per 1000 saldo (0.001 = lot 0.01 untuk saldo 10000)
input int    Layers      = 3;      // jumlah lapis posisi terbuka bersamaan
input int    LayerGap    = 2500;   // jarak minimum antar lapis (poin)
input int    LayerTP     = 1500;   // TP tiap lapis (poin), tutup hanya saat profit
input int    MaxSpread   = 300;    // maks spread untuk entri (poin)
input int    FastMA      = 30;     // rata-rata close M1 untuk arah entri

CTrade trade;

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

double FastAvg()
{
   double s = 0;
   for(int i = 0; i < FastMA; i++) s += iClose(_Symbol, PERIOD_M1, i);
   return(s / FastMA);
}

void OnTick()
{
   double ask = SymbolInfoDouble(_Symbol, SYMBOL_ASK);
   double bid = SymbolInfoDouble(_Symbol, SYMBOL_BID);
   int n = 0;
   double nearest = 1000000;
   for(int i = PositionsTotal() - 1; i >= 0; i--)
   {
      ulong tk = PositionGetTicket(i);
      if(tk == 0) continue;
      if(PositionGetString(POSITION_SYMBOL) != _Symbol) continue;
      if(PositionGetInteger(POSITION_MAGIC) != MagicNumber) continue;
      n++;
      double d = MathAbs(PositionGetDouble(POSITION_PRICE_OPEN) - bid);
      if(d < nearest) nearest = d;
   }
   if(n >= Layers) return;
   if((ask - bid) / _Point > MaxSpread) return;
   if(n > 0 && nearest < LayerGap * _Point) return;

   double lot = NormLot(AccountInfoDouble(ACCOUNT_BALANCE) / 1000.0 * LotPer1000);
   if(bid > FastAvg())
      trade.Sell(lot, _Symbol, 0, 0, NormalizeDouble(bid - LayerTP * _Point, _Digits), "JefzDaily");
   else
      trade.Buy(lot, _Symbol, 0, 0, NormalizeDouble(ask + LayerTP * _Point, _Digits), "JefzDaily");
}
