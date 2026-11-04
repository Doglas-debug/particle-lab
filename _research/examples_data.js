


var authors = [
	[`OCEAN`, `https://space.bilibili.com/693976733?spm_id_from=333.1007.0.0`],
	[`Junior_Mo`,`https://www.mcmod.cn/author/25217.html`],
	[`故知`, `https://space.bilibili.com/445940350?spm_id_from=333.999.0.0`],
];



// colorblock 指令
var commands = [
	// 【作者，名称，指令，地址】 
	[
		`Junior_Mo`, 
		`正方体`, 
		`particleex conditional minecraft:end_rod ~ ~1 ~ 0 1 1 1 0 0 0 0.5 0.5 0.5 '(abs(y)==0.5&!(abs(z)<0.5))|(abs(x)==0.5&(!(abs(z)<0.5)|!(abs(y)<0.5)))' 0.1 0 'vy=0.01' 1.0 null`, 
		authors[1][1]
	],
	[
		`OCEAN`, 
		'立体球', 
		`particleex polarparameter minecraft:firework ~ ~2 ~ 0 1 0 1 0 0 0 0 550 's1=t;s2=t/50;dis=t/10'`, 
		authors[0][1]
	],
	[
		`Junior_Mo`, 
		'锐角星型', 
		`particleex parameter minecraft:end_rod ~ ~4 ~ 0 1 1 1 0 0 0 -3082 3082 'a=5;u=floor(t/78.5)/25;v=t%157/25;x=a*(cos(u)*cos(v))^3;y=a*(sin(u)*cos(v))^3;z=a*sin(v)^3' 1 0 'a=0.05;(vx,,vy,,vz)=(-sin(a),0,-cos(a),,0,1,0,,cos(a),0,-sin(a))*(x*2*sin(a),,0.1,,z*2*sin(a))' 0.1 0`, 
		authors[1][1]],
	[
		`OCEAN`, 
		'旋转的球体', 
		`particleex polarparameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -100.0 100.0 's1,s2,dis=t*10,t*PI/200,10' 0.1 0 'a=0.05;(vx,,vy,,vz)=(-sin(a),0,-cos(a),,0,1,0,,cos(a),0,-sin(a))*(x*2*sin(a),,0.1,,z*2*sin(a));cr=sin(t/7)/2+0.5;cg=sin(t/5)/2+0.5;cb=sin(t/3)/2+0.5' 1.0 null`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'粒子缠绕', 
		`particleex normal minecraft:end_rod ~ ~1 ~ 0.5 0 0.5 1 0 0. 0 10 5 5 500 200 'a=0.08;(vx,,vy,,vz)=(-sin(a),0,-cos(a),,0,1,0,,cos(a),0,-sin(a))*(x*2*sin(a),,0,,z*2*sin(a))' 1.0 null`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'心形曲线', 
		`particleex polarparameter minecraft:end_rod ~ ~17 ~ 1 1 1 1 0 0 0 -100.0 100.0 'dis=t/5;s1=t/7;s2'`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'围圈', 
		`particleex polarparameter minecraft:end_rod ~ ~2 ~ 0 1 1 1 0 0 0 -100.0 100.0 's1,s2,dis=t*10,t*PI/2000,10' 0.1 0 'a=-0.05;(vx,,vz)=(-sin(a),0,-cos(a),,cos(a),0,-sin(a))*(x*2*sin(a),,0.1,,z*2*sin(a))' 1.0 null`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'竖立的圆', 
		`particleex polarparameter minecraft:end_rod ~ ~2 ~ 0.1 1 1 1 0 0 0 -10.0 10.0 'dis=1;s1=1;s2=t' 0.1 0 0 1.0 null`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'散开的圆(循环)', 
		`particleex polarparameter minecraft:end_rod ~ ~1 ~ 0.1 1 1 1 0 0 0 -10.0 10.0 'dis=2;s1=2*t;s2=3' 0.1 0 'i=0.1;(vx,vy,vz)=(x*i,y*i,z*i)' 1.0 null`, 
		authors[0][1]],
	[
		`故知`, 
		'菊型球', 
		`particleex rgbapolarparameter minecraft:end_rod ~ ~5 ~ 0 0 0 -60.0 65.0 's1,s2,dis=t*0.2,t*PI/3.1415926,5;cr,cg,cb=sin(t/7)/4+0.75,sin(t/5)/4+0.75,sin(t/3)/4+0.75;s1=s1*dis;s2=s2*dis' 0.1 0 0 1.0 null`, 
		authors[2][1]],
	[
		`OCEAN`, 
		'粒子升华', 
		`particleex normal minecraft:end_rod ~ ~-10 ~ .2 .5 1 1 0 1.5 0 10 5 10 500 0 null`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'七芒星', 
		`particleex tickparameter minecraft:end_rod ~ ~1 ~ .1 1 .6 1 0 0 0 0.0 1000.0 'x=(0.07*sin(0.04*t+0.225)+-0.1*sin(-0.03*t+0.225))*50;z=(0.07*cos(0.04*t+0.225)+-0.1*cos(-0.03*t+0.225))*50' 1 25 0 'vy=0.0'`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'桃心', 
		`particleex tickparameter minecraft:end_rod ~ ~3 ~ 0.6 0.2 1 1 0 0 0 -3.0 3.0 'x=(16*pow(sin(t),3))/7;y=(13*cos(t)-5*cos(2*t)-2*cos(3*t)-cos(4*t))/7' 0.01 20 0 'vy=0.0'`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'V字形', 
		`particleex tickparameter minecraft:end_rod ~ ~1 ~ 0.1 1 1 1 0 0 0 -10.0 10.0 'x=t;y=abs(t)' 0.1 10 0 'vy=0.0'`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'触手状', 
		`particleex polarparameter minecraft:end_rod ~ ~1 ~ 1 0.1 1 1 0 0 0 -10.0 10.0 's1=t;s2=0.2;dis=tan(t*6)+5)' 0.01 0 'vy=0.0'`, 
		authors[0][1]],
	[
		`OCEAN`, 
		'星星', 
		`particleex parameter minecraft:end_rod ~ ~1 ~ 1 .5 0 1 0 0 0 0.0 1000.0 'x=(0.06*sin(0.02*t+1)+-0.03*sin(-0.03*t+1))*20;z=(0.06*cos(0.02*t+1)+-0.03*cos(-0.03*t+1))*20' 2 0 'vy=0'`, 
		authors[0][1]],
	[
		`Junior_Mo`, 
		'螺旋', 
		`particleex tickparameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0.0 30.0 'y=t/4;x=sin(t);z=cos(t)' 0.1 10 0 'cr=sin(t/7)/2+0.5;cg=sin(t/5)/2+0.5;cb=sin(t/3)/2+0.5'`, 
		authors[1][1]],
	[
		`OCEAN`, 
		'金葵绽放', 
		`particleex polarparameter minecraft:end_rod ~ ~1 ~ 1 1 0.2 1 0 0 0 -2.0 10.0 's1=t*10;s2=t*PI/20;dis=(random()+2)/10' 0.1 0 'i=0.8*0.7^t;(vx,vy,vz)=(x*i,y*i,z*i)'`, 
		authors[0][1]],
	
	// wait add...
];


// together complete
var togetherComplete_commands = [
	[
		`地狱之眼`
	],
	[
		`开场命令*4`, 
		`particleex parameter minecraft:end_rod -23 11 112 1 0.3 1 1 0 0 0 -10.0 10.0 "s=12;x=s*sin(t)^3/100;y=s/3*cos(t)^3/100" 0.01 10 "i=4.7*0.5^t;(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.2 1 1 0 0 0 -10.0 10.0 "s=2;x=cos(t)^3/2*s/100;y=sin(t)^3*s/100" 0.05 8 "i=5*0.48^t;(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.1 1 1 0 0 0 -10.0 10.0 "s=2.4;x=sin(t)*s/100;y=cos(t)*s/100" 0.1 10 "i=5*0.47^t;(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex normal minecraft:end_rod -23 11 112 1 .1 1 1 0 0 0 .1 .1 .1 500 0 "i=2*0.7^t;(vx,vy,vz)=(x*i,y*i,z*i)"`
	],
	[
		`持续命令*4`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.3 1 1 0 0 0 -10.0 10.0 "s=12;x=s*sin(t)^3;y=s/3*cos(t)^3" 0.01 8 "i=0.1*random();(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.1 1 1 0 0 0 -10.0 10.0 "s=2.4;x=sin(t)*s;y=cos(t)*s" 0.1 5 "vy=0.1*y*random()"`,
		`particleex normal minecraft:end_rod ~ ~1 ~ 0.5 0 0.5 1 0 0 0 10 5 10 5 0 "a=0.1;(vx,,vy,,vz)=(-sin(a),0,-cos(a),,0,1,0,,cos(a),0,-sin(a))*(x*2*sin(a),,0,,z*2*sin(a))" 1.0 null`,
		`particleex parameter minecraft:end_rod -23 11.1 112 1 0.2 1 1 0 0 0 -10.0 10.0 "s=2;x=cos(t)^3/2*s;y=sin(t)^3*s" 0.05 1000 "s=0.2;vx=sin(floor(t/5)-1)/35;vy=cos(t/5)/35"`
	],
	[
		`收场命令*4`,
		`particleex clearparticle`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.3 1 1 0 0 0 -10.0 10.0 "s=12;x=s*sin(t)^3;y=s/3*cos(t)^3" 0.01 5 "i=-.5;(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.1 1 1 0 0 0 -10.0 10.0 "s=2.4;x=sin(t)*s;y=cos(t)*s" 0.1 5 "i=-.5;(vx,vy,vz)=(x*i,y*i,z*i)"`,
		`particleex parameter minecraft:end_rod -23 11 112 1 0.2 1 1 0 0 0 -10.0 10.0 "s=2;x=cos(t)^3/2*s;y=sin(t)^3*s" 0.05 5 "i=-.5;(vx,vy,vz)=(x*i,y*i,z*i)"`
	]
];










export { commands, authors }