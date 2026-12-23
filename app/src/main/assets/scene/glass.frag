#version 300 es
precision highp float;out vec4 o;uniform sampler2D S;uniform vec2 R;uniform float dpr;uniform int N;uniform vec4 G[10];uniform float Q[10],K[10],uDay;uniform vec3 uPan;
float sd(vec2 p,vec2 b,float r){vec2 q=abs(p)-b+r;return min(max(q.x,q.y),0.)+length(max(q,0.))-r;}
vec3 tap(vec2 p,float l){return textureLod(S,clamp(p/R,.002,.998),l).rgb;}
vec3 soft(vec2 p,float l,float r){vec3 c=tap(p,l)*2.;c+=tap(p+vec2(r,r*.4),l)+tap(p+vec2(-r*.4,r),l)+tap(p-vec2(r,r*.4),l)+tap(p-vec2(-r*.4,r),l);return c/6.;}
void main(){vec2 p=gl_FragCoord.xy;vec3 c=tap(p,0.);
 vec3 b=tap(p,3.)+tap(p,4.5)+tap(p,6.);b/=3.;c+=max(b-.38,0.)*.5*(1.-uDay);c*=1.-.3*(1.-.7*uDay)*dot(p/R-.5,p/R-.5);
 for(int i=0;i<N;i++){vec2 hs=G[i].zw*.5,q=p-G[i].xy-hs;float d=sd(q,hs,Q[i]);
  if(d>0.){c*=1.-K[i]*mix(.34,.12,uDay)*exp(-max(sd(q+vec2(0,10.*dpr),hs,Q[i]),0.)/(16.*dpr));continue;}
  vec2 e=vec2(1,0);vec2 g=normalize(vec2(sd(q+e.xy,hs,Q[i])-sd(q-e.xy,hs,Q[i]),sd(q+e.yx,hs,Q[i])-sd(q-e.yx,hs,Q[i]))+1e-5);
  float bz=min(24.*dpr,min(hs.x,hs.y)*.8),k=clamp(1.+d/bz,0.,1.),z=k*k*k;vec2 s=-g*z*58.*dpr;float l=mix(4.2,1.,k);
  vec3 f=vec3(soft(p+s*.9,l,7.*dpr).r,soft(p+s,l,7.*dpr).g,soft(p+s*1.12,l,7.*dpr).b);
  // Text sits on this: never brighter than Looks.GLASS.dark, never darker than Looks.GLASS.light
  vec3 dk=.32*(1.-exp(-(f*.5+uPan*.3)/.32)),lt=1.-.275*(1.-exp(-(1.-f*.7-uPan*.3)*.6/.275));
  f=mix(mix(dk,lt,uDay),f*mix(1.15,1.02,uDay),z*.75);
  float li=dot(g,normalize(vec2(-.5,.85)));f+=vec3(1.,.96,.92)*(smoothstep(-2.4*dpr,-.4*dpr,d)*(.16+.6*max(li,0.)+.3*max(-li,0.)))+z*.09*max(li,0.)-uDay*vec3(.16,.15,.14)*smoothstep(-1.6*dpr,-.2*dpr,d)*max(-li,0.);
  c=mix(c,f,smoothstep(0.,-1.2,d)*K[i]);}
 c+=(fract(sin(dot(p,vec2(12.98,78.23)))*43758.5)-.5)/255.;o=vec4(c,1.);}
