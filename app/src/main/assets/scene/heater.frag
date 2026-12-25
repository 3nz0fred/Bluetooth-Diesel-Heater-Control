#version 300 es
precision highp float;out vec4 o;uniform vec2 R;uniform float T,uFan,uFlame,uGlow,uHeat,uFuel,uAir,uFov,uTank,uSlosh,uSoot,uBurn,uPeek,uDay,uPump;uniform vec3 uBg0,uBg1,uTint,uDye,uAbs;uniform vec3 ro;uniform mat3 cam;uniform vec2 off;
float h(vec3 p){p=fract(p*.3183+.1);p*=17.;return fract(p.x*p.y*p.z*(p.x+p.y+p.z));}
float n(vec3 x){vec3 i=floor(x),f=fract(x);f=f*f*(3.-2.*f);return mix(mix(mix(h(i),h(i+vec3(1,0,0)),f.x),mix(h(i+vec3(0,1,0)),h(i+vec3(1,1,0)),f.x),f.y),mix(mix(h(i+vec3(0,0,1)),h(i+vec3(1,0,1)),f.x),mix(h(i+vec3(0,1,1)),h(i+1.),f.x),f.y),f.z);}
float cyl(vec3 p,float a,float b,float r){vec2 d=vec2(length(p.yz)-r,abs(p.x-(a+b)*.5)-(b-a)*.5);return min(max(d.x,d.y),0.)+length(max(d,0.));}
float cap(vec3 p,vec3 a,vec3 b,float r){vec3 q=p-a,e=b-a;return length(q-e*clamp(dot(q,e)/dot(e,e),0.,1.))-r;}
float box(vec3 p,vec3 b){vec3 q=abs(p)-b;return length(max(q,0.))+min(max(q.x,max(q.y,q.z)),0.);}
vec2 u(vec2 a,float d,float m){return d<a.x?vec2(d,m):a;}
// Materials: 1 aluminium (8 turned, darker), 2 dark motor, 3 burner steel, 4 exchanger, 5 glow plug tip, 6 fuel line, 7 brass
vec2 map(vec3 p){vec2 r=vec2(9,0);
 // Fan: one motor with an impeller on each side, mirrored about the middle of the motor. s runs from backplate to inlet
 if(p.x<-1.&&p.y>-1.02){float l=length(p.yz),s=abs(p.x+1.8)-.24,y=clamp(s/.36,0.,1.),k=1.0471976,a=atan(p.z,p.y)-uFan,g=a+(l-.3)*1.7-y*y*.85,b=mod(g+k*.5,k)-k*.5,w=mix(.016,.007,smoothstep(.15,.6,l)),q=l-mix(.655,.47,y*y*(3.-2.*y));
  // Six full blades with six shorter ones between them, thinner towards the tips
  float full=max(abs(sin(b)*l)-w,max(s-.36,-s)),part=max(abs(sin(mod(g,k)-k*.5)*l)-w,max(s-.2-.05*l,-s));
  r=u(r,max(min(full,part),q)*.6-.002,1.);
  // Hub flaring into the back plate, then the shaft nut
  r=u(r,max(l-.115-.4*pow(1.-clamp(s/.36,0.,1.),3.2),max(s-.375,-s))*.62-.004,8.);
  float nut=max(max(abs(cos(mod(a,k)-k*.5)*l)-.062,s-.4),.3-s)-.006;r=u(r,nut,7.);r=u(r,max(l-.026,abs(s-.38)-.05)-.004,1.);
  r=u(r,max(l-.665+.012*smoothstep(-.01,.02,s),abs(s)-.014)-.007,8.);
  // Motor: ribbed body with an end ring on each side
  float mx=p.x+1.8;r=u(r,(cyl(p,-1.97,-1.63,.3+.007*cos(mx*75.)*step(abs(mx),.13))-.025)*.8,2.);r=u(r,max(abs(l-.325)-.012,abs(abs(mx)-.165)-.018)-.004,1.);}
 float cut=max(-p.z+.02,-p.y-.24);
 float tube=max(abs(length(p.yz)-.52)-.025,abs(p.x+.17)-.93);
 r=u(r,max(tube,-max(cut,-1.))+0.,3.);
 r=u(r,cyl(p,-1.16,-1.1,.52),3.);
 // Exchanger: fins run lengthways, along the airflow
 if(p.x>.55){float l=length(p.yz),k=.2856,g=mod(atan(p.z,p.y)+k*.5,k)-k*.5,c=max(abs(l-.44)-.05,abs(p.x-1.6)-.82),f=max(max(abs(sin(g)*l)-.016,max(l-.76,.42-l)),abs(p.x-1.62)-.76)-.008;r=u(r,min(c,f),4.);r=u(r,cyl(p,.76,.8,.52),3.);}
 r=u(r,cap(p,vec3(-.98,1.02,.1),vec3(-.93,.72,.08),.085),7.);r=u(r,cap(p,vec3(-.93,.72,.08),vec3(-.8,.2,.04),.042),5.);
 r=u(r,cap(p,vec3(2.2,-1.22,.3),vec3(-.98,-1.22,.3),.045),6.);r=u(r,cap(p,vec3(-.98,-1.22,.3),vec3(-.98,-.5,.1),.045),6.);r=u(r,cap(p,vec3(-.98,-.5,.1),vec3(-.98,-.1,.02),.035),6.);
 r=u(r,box(p-vec3(.55,-1.22,.3),vec3(.26,.1,.1))-.035,7.);return r;}
float nE=.0016;   // how far apart a slope is measured: about half a pixel, so thin bright edges do not break into dashes
vec3 nor(vec3 p){vec2 e=vec2(1,-1)*nE;return normalize(e.xyy*map(p+e.xyy).x+e.yyx*map(p+e.yyx).x+e.yxy*map(p+e.yxy).x+e.xxx*map(p+e.xxx).x);}
vec3 env(vec3 d){float a=smoothstep(.12,.0,abs(d.y-.62+d.x*.15))*smoothstep(.95,.5,abs(d.x));float b=smoothstep(.1,.0,abs(d.x+.78))*smoothstep(.8,.1,abs(d.y));
 return mix(uBg0*.8+vec3(.012),uBg1*1.2+vec3(.05),smoothstep(-.5,.8,d.y))*mix(1.,.16,uDay)+vec3(1.,.95,.9)*a*mix(2.4,1.5,uDay)+uTint*b*1.5;}
float gl(vec3 p){vec2 d=vec2(length(p.yz)-.72,abs(p.x-.02)-2.3);return min(max(d.x,d.y),0.)+length(max(d,0.))-.27;}
vec3 gn(vec3 p){vec2 e=vec2(.002,0);return normalize(vec3(gl(p+e.xyy)-gl(p-e.xyy),gl(p+e.yxy)-gl(p-e.yxy),gl(p+e.yyx)-gl(p-e.yyx)));}
const vec3 TC=vec3(3.25,-.8,1.55),TB=vec3(.72,.6,.42);
// Tank fittings: brass cap, pick-up tube, and the line to the pump
vec2 map2(vec3 p){vec3 q=p-TC;vec2 r=vec2(9,0);float c=max(length(q.xz-vec2(.36,0))-.17-.012*cos(atan(q.z,q.x-.36)*14.),abs(q.y-.68)-.07);r=u(r,c-.012,7.);r=u(r,max(length(q.xz-vec2(-.38,0))-.085,abs(q.y-.64)-.05)-.01,1.);
 r=u(r,cap(q,vec3(-.38,.72,0),vec3(-.38,-.5,0),.03),1.);r=u(r,cap(q,vec3(-.38,.72,0),vec3(-.92,.72,-.1),.038),6.);r=u(r,cap(q,vec3(-.92,.72,-.1),vec3(-.98,-.42,-1.25),.038),6.);r=u(r,cap(p,TC+vec3(-.98,-.42,-1.25),vec3(2.2,-1.22,.3),.038),6.);return r;}
vec3 nor2(vec3 p){vec2 e=vec2(1,-1)*nE;return normalize(e.xyy*map2(p+e.xyy).x+e.yyx*map2(p+e.yyx).x+e.yxy*map2(p+e.yxy).x+e.xxx*map2(p+e.xxx).x);}
float tk(vec3 p){return box(p-TC,TB-.13)-.13;}
vec3 tn3(vec3 p){vec2 e=vec2(.002,0);return normalize(vec3(tk(p+e.xyy)-tk(p-e.xyy),tk(p+e.yxy)-tk(p-e.yxy),tk(p+e.yyx)-tk(p-e.yyx)));}
float wave(vec2 p){return uSlosh*(.1*sin(p.x*2.6+T*5.2)+.035*sin(p.x*6.-T*7.+p.y*4.))+.006*sin(p.x*9.+T*2.2)*uAir+.005*sin(p.y*13.-T*2.7+p.x*5.)*uAir;}
vec3 heat(float t){return vec3(1.,.27,.05)*smoothstep(.15,1.,t)*.75+vec3(1.,.62,.2)*smoothstep(.7,1.4,t)*.55;}
float flick(){return .85+.15*n(vec3(T*7.,0,0));}
vec3 flame(vec3 a,vec3 d,float t0,float t1){vec3 c=vec3(0);float L=.25+1.45*uFlame,dt=(t1-t0)/26.;if(uFlame<.02||dt<=0.)return c;float t=t0+dt*h(vec3(gl_FragCoord.xy,fract(T)));
 for(int i=0;i<26;i++,t+=dt){vec3 p=a+d*t;float x=(p.x+1.02)/L;if(x<0.||x>1.15)continue;float l=length(p.yz);vec3 q=vec3(p.x*2.6-T*4.2,p.yz*5.+vec2(0,T*.6));float w=n(q)*.6+n(q*2.1)*.3+n(q*4.3)*.12;
  float rad=(.12+.32*sqrt(clamp(x*1.5,0.,1.)))*(1.05-x*.62);float s=smoothstep(rad,rad*.15,l+(w-.5)*.42*(.35+x));s*=smoothstep(1.15,.55,x+w*.35-.12);
  vec3 k=mix(vec3(.12,.35,1.),vec3(1.,.36,.06),smoothstep(.05,.3,x));k=mix(k,vec3(1.,.82,.42),s*s*smoothstep(.12,.35,x));c+=k*s*dt*4.4*(.45+uFlame);}
 return c;}
vec3 lit(vec3 p,vec3 dir,float hit,float fl){vec3 N=nor(p);vec3 L=normalize(vec3(-.45,.9,.6)),al=vec3(.62,.63,.65);float ro2=.35;
   if(hit==2.)al=vec3(.045);if(hit==1.)al=vec3(.8,.82,.85);if(hit==8.)al=vec3(.5,.52,.55);if(hit==3.)al=vec3(.36,.31,.29);if(hit==4.)al=vec3(.5,.44,.41);if(hit==5.)al=vec3(.4);if(hit==6.)al=vec3(.5,.22,.08);if(hit==7.)al=vec3(.78,.5,.24);
   // Carbon crust on the inside of the burner, with ember edges while it burns off
   float cr=0.,em=0.;if(hit==3.&&length(p.yz)<.527){float w=smoothstep(.24,.76,n(p*6.)*.5+n(p*15.)*.32+n(p*34.)*.18),e=uSoot*1.02-.03;cr=smoothstep(w-.1,w+.04,e)*smoothstep(0.,.06,uSoot);em=cr*(1.-smoothstep(.0,.13,abs(e-w-.02)))*uBurn;N=normalize(N+cr*1.5*(vec3(n(p*24.),n(p*24.+9.),n(p*24.+21.))-.5)+cr*.8*(vec3(n(p*60.),n(p*60.+5.),n(p*60.+31.))-.5));al=mix(al*(1.-.45*uPeek),vec3(.055,.045,.042)*(.5+n(p*19.)),cr);}
   float ao=clamp(map(p+N*.09).x/.09,.15,1.)*clamp(map(p+N*.25).x/.25+.25,.3,1.);
   vec3 c=al*(max(dot(N,L),0.)*.62+.09+.09*N.y+uDay*(hit==3.?.02:.22))*ao;if(hit==1.||hit==8.)c+=al*(.34*max(dot(N,normalize(vec3(-.75,.15,.65))),0.)+.16*pow(1.-max(dot(N,-dir),0.),3.))*ao;c+=al*env(reflect(dir,N))*(hit==6.||hit==3.?.4:hit==2.?.5:.85*(1.-.55*cr))*ao+(hit==3.?al*uPeek*mix(.1,1.5,cr)*(.25+.9*max(dot(N,normalize(vec3(.35,.5,.8))),0.)):vec3(0))+vec3(.5,.36,.27)*cr*uPeek*pow(max(dot(reflect(dir,N),normalize(vec3(.3,.6,.75))),0.),9.)*.55;
   vec3 lp=vec3(-.35+.4*uFlame,0.,.12)-p;float ld=dot(lp,lp);c+=al*vec3(1.,.42,.13)*fl*(max(dot(N,normalize(lp)),0.)*.8+.2)*1.5/(1.+ld*3.2);
   if(hit==3.){c+=heat(uHeat*.9)*.35*smoothstep(-1.1,.6,p.x)*(1.-cr);c+=vec3(2.6,.62,.1)*em*(.55+.45*n(p*13.+vec3(0,T*2.5,T)));}
   if(hit==4.)c+=heat(uHeat*(1.12-(p.x-.8)*.3))*(.35+.5*smoothstep(.76,.42,length(p.yz)));
   if(hit==5.)c+=vec3(1.6,.6,.2)*uGlow*smoothstep(.72,.2,p.y)*2.4;
   if(hit==6.){float s=p.y>-1.15?.98+(p.y+1.22):-p.x;float d=smoothstep(.62,.95,sin(s*9.-uFuel*6.2832));c+=vec3(1.,.55,.12)*(.12+d*mix(.1,1.25,uPump));}
   return c;}
// The light on the glass shell where a ray meets it
vec3 shine(vec3 p,vec3 rd,vec3 N,out float rf){float k=1.-max(dot(N,-rd),0.),f=pow(k,4.);rf=min(1.,f+.55*pow(k,1.6));return env(reflect(rd,N))*(.045+.7*f)*(1.-.5*uDay)+vec3(.8,.9,.95)*f*.06;}
void main(){vec2 v=(gl_FragCoord.xy-.5*R)/R.y*2.-off;vec3 rd=cam*normalize(vec3(v*uFov,-1.));nE=clamp(9.*uFov/R.y,.0016,.006);float fl=uFlame*flick();
 vec3 col=mix(uBg0,uBg1,exp(-dot(v,v)*.55));
 float far=1e3;
 if(rd.y<0.){float t=(-1.42-ro.y)/rd.y;vec3 p=ro+rd*t;float k=exp(-dot(p.xz,p.xz)*.07);vec3 rr=vec3(rd.x,-rd.y,rd.z);col=mix(col,uBg0*mix(1.5,.9,uDay)+vec3(.006)+env(rr)*.09,k);
  col+=vec3(1.,.38,.12)*fl*.55/(1.+dot(p-vec3(-.2,0,0),p-vec3(-.2,0,0))*1.1)*k;col+=heat(uHeat)*.28/(1.+dot(p.xz-vec2(1.6,0),p.xz-vec2(1.6,0))*1.6);
  float sh=smoothstep(1.3,.2,abs(p.z))*smoothstep(3.,2.2,abs(p.x));col*=1.-.45*sh;far=t;}
 // Air: cool in at the fan, warm out at the exchanger
 {float t=-ro.z/rd.z;vec3 p=ro+rd*t;if(t>0.&&t<far&&abs(p.x)>2.5&&abs(p.y)<1.1){float s=sign(p.x),e=abs(p.x)-2.5;float w=n(vec3(p.x*1.1-T*3.2*uAir,p.y*13.+n(vec3(p.x*1.5-T*2.,p.y*2.,3.))*2.,2.));w=pow(w,5.)*uAir*smoothstep(1.1*(1.+e*.1),.2,abs(p.y))*smoothstep(0.,.25,e)*exp(-e*.8);vec3 ac=s>0.?mix(vec3(.5),vec3(1.7,.62,.2),clamp(uHeat*1.4,0.,1.)):vec3(.35,.85,1.05);col=mix(col+w*ac*1.3,mix(col,ac*vec3(.75,.6,.6),clamp(w*2.6,0.,.85)),uDay);}}
 vec3 bc=vec3(0.,-.12,0.),bs=vec3(2.68,1.24,1.02),m=1./rd,a=m*(ro-bc),b=abs(m)*bs,t1=-a-b,t2=-a+b;float tn=max(max(t1.x,t1.y),t1.z),tf=min(min(t2.x,t2.y),t2.z);
 if(tn<tf&&tf>0.){tn=max(tn,0.);
  float px=2.*uFov/R.y,tg=tn,gm=1.,gt=0.;bool g=false;for(int i=0;i<36;i++){float d=gl(ro+rd*tg);if(d<.002){g=true;break;}if(d<gm*px*tg){gm=d/(px*tg);gt=tg;}tg+=d;if(tg>tf)break;}
  vec3 dir=rd,o2=ro;vec3 rim=vec3(0);float rf=0.;if(g){vec3 p=ro+rd*tg,N=gn(p);rim=shine(p,rd,N,rf);vec3 bent=normalize(mix(rd,refract(rd,N,.82),.3));dir=bent;o2=p-bent*tg;}
  else if(gt>0.){vec3 p=ro+rd*gt;rim=shine(p,rd,gn(p),rf)*(1.-gm);rf*=1.-gm;}
  // Edges: a ray that slips past a part within a pixel (pd at pt) takes on some of its colour, so outlines are smooth
  float t=tn,hit=0.,pd=9.,pt=0.,pm=0.,et=0.,eh=0.,ec=0.;for(int i=0;i<110;i++){vec2 d=map(o2+dir*t);if(d.x<px*t*.4){hit=d.y;break;}
   if(d.x>pd&&ec==0.&&pd<px*pt*1.4){ec=1.4-pd/(px*pt);et=pt;eh=pm;}pd=d.x;pt=t;pm=d.y;t+=d.x*.82;if(t>tf+.3)break;}
  if(hit>0.)col=lit(o2+dir*t,dir,hit,fl);
  if(ec>0.)col=mix(col,min(lit(o2+dir*et,dir,eh,fl),vec3(1.4)),min(ec,1.));
  float fa=max(tn,0.),fb=min(t,tf);
  // Clip the flame march to the burner cylinder
  vec2 od=o2.yz,dd=dir.yz;float A=dot(dd,dd),B=dot(od,dd),C=dot(od,od)-.24,D=B*B-A*C;if(D>0.){D=sqrt(D);fa=max(fa,(-B-D)/A);fb=min(fb,(-B+D)/A);col+=flame(o2,dir,fa,fb)*(1.-.72*uPeek);}
  col=col*(1.-.62*uDay*rf)+rim;}

 // Fuel tank: clear shell, liquid tinted by how much of it the ray crosses
 {vec3 m2=1./rd,a2=m2*(ro-vec3(3.05,-.62,1.18)),b2=abs(m2)*vec3(1.02,.84,.98),q1=-a2-b2,q2=-a2+b2;float n2=max(max(q1.x,q1.y),q1.z),f2=min(min(q2.x,q2.y),q2.z);
 if(n2<f2&&f2>0.){float t=max(n2,0.);bool h2=false;float mt=0.;for(int i=0;i<56;i++){vec2 d=map2(ro+rd*t);if(d.x<.0045*t*uFov){h2=true;mt=d.y;break;}t+=d.x*.85;if(t>f2)break;}
  float ts=h2?t:1e3;if(h2){vec3 p=ro+rd*t,N=nor2(p),L=normalize(vec3(-.45,.9,.6)),al=mt==7.?vec3(.78,.5,.24):mt==6.?vec3(.5,.22,.08):vec3(.6);col=al*(max(dot(N,L),0.)*.65+.12+uDay*.2)+al*env(reflect(rd,N))*.8;if(mt==6.)col+=vec3(1.,.55,.12)*(.1+mix(.08,1.1,uPump)*smoothstep(.62,.95,sin((p.y-p.z)*9.-uFuel*6.2832)));}
  float te=max(n2,0.);bool g2=false;for(int i=0;i<44;i++){float d=tk(ro+rd*te);if(d<.0015){g2=true;break;}te+=d;if(te>f2)break;}
  if(g2){vec3 p=ro+rd*te,N=tn3(p);float tx=te+.06;for(int i=0;i<26;i++){float d=-tk(ro+rd*tx);if(d<.002)break;tx+=max(d,.012);}
   float xe=min(tx,ts),lv=TC.y-TB.y+.05+uTank*(2.*TB.y-.14),hh=lv+wave(p.xz),l0=te,l1=te;bool top=false;
   if(p.y<hh){l1=xe;if(rd.y>0.){float tp=(hh-ro.y)/rd.y;l1=min(xe,tp);}}else if(rd.y<0.){float tp=(lv-ro.y)/rd.y;tp=(lv+wave((ro+rd*tp).xz)-ro.y)/rd.y;if(tp<xe){l0=tp;l1=xe;top=true;}}
   float len=max(l1-l0,0.);vec3 dye=mix(uDye,vec3(1.7,.13,.05),smoothstep(.2,.1,uTank));
   if(len>0.){vec3 c=ro+rd*mix(l0,l1,.5);float dp=clamp((lv-c.y)/1.1,0.,1.);col=col*exp(-len*uAbs)+dye*(1.-exp(-len*1.15))*(.3-.17*dp+.16*smoothstep(1.1,.0,length(c.xy-TC.xy-vec2(-.1,.1))));
    // Bubbles rise from the pick-up while the pump draws
    vec3 bp=ro+rd*mix(l0,l1,.35);vec2 g=vec2(bp.x*7.,bp.y*7.-T*1.1),id=floor(g);float rn=h(vec3(id,4.));vec2 o3=fract(g)-.5-.28*vec2(sin(rn*40.+T),cos(rn*70.));float bb=smoothstep(.035,.0,abs(length(o3)-.09*rn))*step(.72,rn)*uPump;col+=vec3(1.,.7,.35)*bb*.5;}
   if(top){vec2 s=(ro+rd*l0).xz,e=vec2(.02,0);vec3 wn=normalize(vec3(wave(s-e)-wave(s+e),.04,wave(s-e.yx)-wave(s+e.yx)));col+=env(reflect(rd,wn))*(.05+.8*pow(1.-max(dot(wn,-rd),0.),4.))+dye*.09;}
   col+=vec3(1.,.72,.36)*smoothstep(.014,.0,abs(p.y-hh))*.75;
   vec3 q=p-TC;if(q.z>TB.z-.05){float y2=(q.y+TB.y-.05)/(2.*TB.y-.14),k=fract(y2*4.+.5)-.5;float wd=.12;col+=vec3(.9)*smoothstep(.018,.008,abs(k)*.27)*step(TB.x-.1-wd,q.x)*step(q.x,TB.x-.1)*step(.05,y2)*step(y2,1.05)*.5;}
   float f=pow(1.-max(dot(N,-rd),0.),3.);col=col*(1.-uDay*min(.6,f*.6+.3*pow(1.-max(dot(N,-rd),0.),1.4)))+env(reflect(rd,N))*(.05+.75*f)*(1.-.5*uDay)+vec3(.85,.9,.95)*f*.09;}}}
 col=col*(2.51*col+.03)/(col*(2.43*col+.59)+.14);o=vec4(pow(clamp(col,0.,1.),vec3(1./2.2)),1.);}
