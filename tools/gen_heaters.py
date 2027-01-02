"""One snapshot per heater type, from the real protocol code, for SupportedScreensTest.

Run from the folder of the Windows app: python android/tools/gen_heaters.py
"""
import json,sys,struct
sys.path[:0]=['.','tests']
import test_supported_only as t
from heater_app.units import shown
from heater_app.protocols.cronus import CronusProtocol
from heater_app.protocols.fdik import FDIKProtocol
from heater_app.protocols.abba import ABBAProtocol
from heater_app.protocols.aa import AAProtocol
def snap(p,label,cfg={}):
    return dict(seq=1,link='connected',demo=False,device=dict(address='AA:BB:CC:DD:EE:FF',name=label),family=p.family,family_label=label,controls_locked=p.controls_locked,stop_only=p.stop_only,open_modes=p.open_modes(),programmes_supported=p.supports_programmes(),state=p.state.to_dict(),caps=p.capabilities().to_dict(),shown=shown(p,cfg),status_age=0.2,fresh=True,program=None,usage=None,history=[],log=[],devices=[],scanning=False,error=None,last_device='',last_device_name='')


def samples():
    """name: (protocol with its readings, label, settings of this app)"""
    out={}
    p=AAProtocol(); p.parse(t.PLAIN66); out['plain']=(p,'Older AA66',{'show_temp_unit':'F','show_altitude_unit':'ft'})
    out['enc']=(t.enc(b8=2,b31=1),'AA66 encrypted')
    out['v21']=(t.v21(b10=2,b11=2,b12=21,b14=3,b37=20),'Sunster V2.1')
    out['neo']=(t.neo(),'Neo'); out['neo_pw']=(t.neo(own=12345678),'Neo, other password')
    out['hg']=(t.hg(),'HeatGenie'); out['hg_fault']=(t.hg(state=6,fault=4),'HeatGenie fault')
    p=FDIKProtocol(); p.parse(t.H('aa55bd00320cfa')); out['fdik']=(p,'FDIK')
    p=ABBAProtocol(); p.parse(bytes.fromhex('abba11cc01010f05000c002500e20000000000006b')); out['cc']=(p,'HeaterCC')
    p=t.hc(version='MVP2_3'); p.parse(t.build_frame(0x0F0B,t.H('0200A1140303A2160202'))); out['hc']=(p,'Hcalory MVP2.3')
    out['mvp1']=(t.hc(t.HcaloryProtocol,'MVP1'),'Hcalory MVP1')
    p=CronusProtocol(); p.status_request()
    for i,v in {17:'02',36:'01',40:'00',50:'47',49:'03',48:'00',32:'46',24:'3138',53:'3c'}.items():
        b=bytes.fromhex(v); p.parse(bytes(4)+bytes((0x56,0,3+len(b),i,0,len(b)))+b)
    out['cronus']=(p,'Webasto')
    return {k: (*v, {})[:3] for k, v in out.items()}


if __name__ == '__main__':
    with open('android/app/src/androidTest/resources/heaters.json', 'w', encoding='utf-8', newline='\n') as f:
        json.dump({k: snap(*v) for k, v in samples().items()}, f, ensure_ascii=False, indent=1)
