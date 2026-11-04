import { set } from "./basic/set.js";
import { launchGreet } from './basic/date.js'
import { setTheme } from '../assets/js/Theme.js'

init();

function init() {
	setTheme(localStorage.theme);
	launchGreet();
}

$('nav ul').on('click', 'li', (e) => {
	let page = $(e.target).attr('data-page');
	setPage(page);
});


initPage();

function setPage(page) {

	$('nav ul li').removeClass('active');
	$(`nav ul li[data-page="${page}"]`).addClass('active');


	// src 设为当前页面的js文件
	$('.content').attr('src', `pages/${page}/index.html`);

	// 切换页面时，保存当前页面的索引
	localStorage.setItem('page', page);

	console.log(location.hash);
	location.hash = page;
}

function initPage() {

	if (location.hash === '') {
		const page = localStorage.getItem('page') || 'creation';

		localStorage.page = page;

		setPage(page);
	} else {
		const page = location.hash.slice(1);
		setPage(page);
	}

	
}