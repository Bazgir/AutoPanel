import re,sys
d=sys.argv[1]; p=d+'/AndroidManifest.xml'; s=open(p,encoding='utf-8').read(); N='com.andrerinas.openheadunit.'
def cut(s,tag,name):
    r=re.compile(r'\n[ \t]*<%s [^>]*android:name="%s"[^>]*?(/>|>.*?</%s>)'%(tag,re.escape(name),tag),re.S)
    s,n=r.subn('',s,1); assert n==1,name; return s
s=cut(s,'activity',N+'main.MainActivity'); s=cut(s,'activity-alias',N+'CarLauncherAlias')
new='''
        <activity android:name="se.autopanel.link.Home" android:exported="false" android:excludeFromRecents="true" android:noHistory="true" android:taskAffinity="" android:theme="@android:style/Theme.NoDisplay"/>
        <activity-alias android:name="com.andrerinas.openheadunit.main.MainActivity" android:targetActivity="se.autopanel.link.Home" android:exported="false"/>
        <provider android:name="se.autopanel.link.Seed" android:authorities="se.autopanel.link.seed" android:exported="false" android:initOrder="1000"/>
    </application>'''
s,n=re.subn(r'\n[ \t]*</application>',lambda m:new,s,1); assert n==1
# Only AutoPanel may send it commands
def attr(s,name,old,new):
    i=s.index('android:name="%s"'%name); a=s.rfind('<',0,i); b=s.index('>',i); t=s[a:b]; assert old in t,(name,t)
    return s[:a]+t.replace(old,new,1)+s[b:]
s=attr(s,N+'automation.AutomationReceiver','<receiver ','<receiver android:permission="se.autopanel.permission.CONTROL" ')
for n in ('main.AutomationActivity','aap.AapProjectionActivity'): s=attr(s,N+n,'android:exported="true"','android:exported="false"')
open(p,'w',encoding='utf-8').write(s)
y=d+'/apktool.yml'; t=open(y).read(); t=t.replace('versionCode: 133','versionCode: 1332').replace('versionName: 4.2.2','versionName: 4.2.2-autopanel2'); open(y,'w').write(t)
